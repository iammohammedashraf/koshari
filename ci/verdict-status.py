#!/usr/bin/env python3
"""Publish the Gemini verdict as a commit status on a pull request's exact head.

D-052: the required check has to be published by a trusted default-branch workflow that
recomputes the verdict on every event that can change which pull request owns a head, and
it has to fail closed. This script owns the last step: it takes the gate's exit code and
the head the gate verified, works out which pull request this run is about, reads the pull
request's head again for itself, and publishes one status.

A commit status belongs to a commit, not to a pull request, and it carries one context, so
two pull requests that share a head share one status. A status that outlives the pull
request that earned it can be inherited by a later pull request whose reviewed scope is
different. Issue 208 is that defect, and three rules close it here:

  * A success is published only when the pull request this run evaluated is the only open
    pull request at that head, and the gate passed for that same head (decide).
  * A pull request that closes without merging withdraws the approval on its head at once,
    so green never outlives the pull request that earned it (decide_closed).
  * The workflow recalculates on pull request opened, reopened, synchronize,
    ready_for_review, converted_to_draft and closed, as well as on comment and dispatch events
    (resolve_event, evaluate), so a head that gains a second claimant is decided again
    while that claimant's own checks are still running.
  * The head is read again immediately before a success is posted, and a success whose head
    has moved is published as a failure instead (recheck_head).

Everything else - a moved head, no verdict data, a failed gate, a state this script does not
recognise - publishes failure or error. If the pull request itself cannot be read, nothing is
published at all, which for a required check means the pull request stays blocked rather than
passing on a stale status.
"""

import argparse
import http.client
import json
import os
import re
import socket
import sys
import urllib.error
import urllib.request

API = os.environ.get("GITHUB_API_URL", "https://api.github.com")
TOKEN = os.environ.get("GITHUB_TOKEN", "")
REPO = os.environ.get("GITHUB_REPOSITORY", "")
SERVER = os.environ.get("GITHUB_SERVER_URL", "https://github.com")
RUN_ID = os.environ.get("GITHUB_RUN_ID", "")
REQUEST_TIMEOUT = 20
CONTEXT = os.environ.get("VERDICT_STATUS_CONTEXT", "verdict/gemini-approval")
# The check run this publisher owns. It carries the same decision as the status, and it exists
# because a check has to land on the pull request's head when the verdict arrives after the push:
# a run started by `issue_comment` attaches its own check runs to the default branch, so only a
# default-branch publisher holding `checks: write` can put this result on the head. The name is
# the required context, so it is fixed and is not read from the event.
CHECK_NAME = os.environ.get("VERDICT_CHECK_NAME", "verdict-present")
CHECK_CONCLUSION = {"success": "success", "failure": "failure", "error": "failure"}
CHECK_TITLE = {"success": "a verdict names this head",
               "failure": "no current verdict names this head",
               "error": "the verdict could not be established for this head"}
SHA40 = re.compile(r"^[0-9a-f]{40}$")
# A pull request number in the one form the concurrency group and the claimant set agree on:
# ASCII digits, no leading zero. `isdigit()` is not enough, because it accepts leading zeroes and
# non-ASCII digits, and GitHub resolves `/pulls/0210` to pull request 210. Such an input would
# resolve to a number the claimant set never contains, and the run would publish an error over a
# status it never read.
CANONICAL_NUMBER = re.compile(r"[1-9][0-9]*")
MAX_DESCRIPTION = 140


class PublishError(Exception):
    pass


def api(method, path, payload=None):
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    req = urllib.request.Request(API + path, data=data, method=method, headers={
        "Accept": "application/vnd.github+json",
        "Authorization": "Bearer " + TOKEN,
        "X-GitHub-Api-Version": "2022-11-28",
        "User-Agent": "koshari-verdict-status",
        "Content-Type": "application/json",
    })
    try:
        with urllib.request.urlopen(req, timeout=REQUEST_TIMEOUT) as r:
            raw = r.read()
    except urllib.error.HTTPError as e:
        raise PublishError("GitHub returned %s for %s %s" % (e.code, method, path)) from None
    except urllib.error.URLError as e:
        raise PublishError("the request to %s %s failed (%s)"
                           % (method, path, str(e.reason)[:120])) from None
    except (socket.timeout, http.client.HTTPException, OSError) as e:
        raise PublishError("the response to %s %s could not be read (%s)"
                           % (method, path, type(e).__name__)) from None
    if not raw.strip():
        raise PublishError("GitHub returned an empty body for %s %s" % (method, path))
    try:
        return json.loads(raw.decode("utf-8"))
    except (UnicodeDecodeError, ValueError):
        raise PublishError("GitHub returned a body that was not readable JSON for %s %s"
                           % (method, path)) from None


def short(sha):
    return sha[:12] if isinstance(sha, str) and len(sha) >= 12 else "unknown"


def prs_at_head(sha, api_fn=None):
    """Every pull request, open or closed, whose head is exactly this commit."""
    if not isinstance(sha, str) or not SHA40.match(sha.lower()):
        return []
    prs = (api_fn or api)("GET", "/repos/%s/commits/%s/pulls" % (REPO, sha.lower()))
    out = []
    for pr in prs or []:
        if not isinstance(pr, dict):
            continue
        head = (pr.get("head") or {}).get("sha")
        if isinstance(head, str) and head.lower() == sha.lower():
            out.append(pr)
    return out


def open_prs_for(sha, api_fn=None):
    """Every open pull request whose head is exactly this commit, in number order.

    This reads the pull requests GitHub associates with the commit, which is not an inventory
    of open pull requests at it: for a commit that is already on the default branch the same
    call returns the merged pull request that introduced it, which is then dropped because it
    is not open. A pull request into another base whose head is already on the default branch
    therefore reads as having no open claimant and is published as an error. That is the
    fail-closed direction: it can turn a would-be success into an error and never the reverse,
    so it is recorded here rather than answered with a paginated walk of every open pull
    request on every run.
    """
    numbers = [str(pr.get("number")) for pr in prs_at_head(sha, api_fn=api_fn)
               if pr.get("state") == "open"]
    return sorted(numbers, key=lambda n: (len(n), n))


def decide(gate_exit, gate_head, live_head, shared_by=None, pr=None):
    """(state, description), or (None, reason) when no status may be published at all.

    Pure, so the fail-closed matrix can be tested without a network. `live_head` is what
    the pull request says now; `gate_head` is what the gate verified; `gate_exit` is the
    gate's exit code, or None when the gate step produced nothing readable.
    """
    if not isinstance(live_head, str) or not SHA40.match(live_head.lower()):
        return None, "the pull request head could not be read as a full commit SHA"
    live_head = live_head.lower()
    # A commit status is attached to a SHA and carries one context, so two open pull requests that
    # share a head would share one status: an approval on one would make the other pass without a
    # verdict of its own. Ambiguous is not success.
    if shared_by and len(shared_by) > 1:
        return "failure", "head shared by #%s" % ", #".join(str(n) for n in shared_by)
    # The pull request this run evaluated has to be one of the open pull requests at the head it
    # is about. When the two reads disagree, the head is not established and nothing about it is.
    if pr is not None and shared_by is not None and str(pr) not in [str(n) for n in shared_by]:
        return "error", "#%s is not an open pull request at %s" % (pr, short(live_head))
    if not isinstance(gate_exit, int) or gate_exit not in (0, 1):
        return "error", "no readable verdict for %s" % short(live_head)
    if not isinstance(gate_head, str) or not SHA40.match(gate_head.lower()):
        return "error", "no verified head for %s" % short(live_head)
    gate_head = gate_head.lower()
    if gate_head != live_head:
        return "error", "head moved while the verdict was checked (%s)" % short(live_head)
    if gate_exit == 0:
        owner = "#%s " % pr if pr is not None else ""
        return "success", "approved %sat %s" % (owner, short(live_head))
    return "failure", "no current approval at %s" % short(live_head)


def decide_closed(number, head, merged):
    """(state, description) for a pull request that has closed, or (None, reason).

    A success on a head is withdrawn the moment the pull request that earned it closes
    without merging: a later pull request at the same head would otherwise inherit it with
    no verdict of its own, which is issue 208. A merge is not withdrawn - the head is in
    the base branch, and a new pull request cannot carry it as a head with anything to
    review. That case is left to the recalculation a newly opened pull request triggers.

    The withdrawal does not check who else is still claiming the head. If another open pull
    request shares it, that pull request goes red until its own next recalculation
    republishes its approval. That is deliberate: the status standing there was published
    for a head two pull requests were claiming, so leaving it is the one thing that cannot
    be justified, and a false success is worse than one extra recalculation.
    """
    if not isinstance(head, str) or not SHA40.match(head.lower()):
        return None, "the closed pull request's head could not be read as a full commit SHA"
    if merged:
        return None, "#%s merged; its head keeps the status it earned" % (number,)
    return "failure", "#%s closed without merging; approval withdrawn" % (number,)


def read_pr(number, api_fn=None):
    """One pull request, or PublishError when it cannot be read."""
    pr = (api_fn or api)("GET", "/repos/%s/pulls/%s" % (REPO, number))
    if not isinstance(pr, dict):
        raise PublishError("the pull request #%s was not returned as an object" % (number,))
    return pr


def live_head(number, api_fn=None):
    head = (read_pr(number, api_fn=api_fn).get("head") or {}).get("sha")
    return head if isinstance(head, str) else ""


def recheck_head(prs, decided_head, api_fn=None):
    """(state, detail) when a success may not be published as decided, else (None, "").

    Reads the pull request's head again, immediately before the status is posted, and refuses
    the success if it has moved. What it substitutes is published on the head that was decided,
    so a sha that has stopped being the head does not keep a green standing on it.

    The claimant set is re-read as well, because a head that has not moved can still have
    gained a second owner. Two open pull requests at one head share one status: a second one
    opening there publishes failure for the shared head, and the two runs sit in different
    concurrency groups, so neither cancels the other. Without this read the first pull
    request's run would post success over that failure, which is the reuse this script exists
    to narrow (issue 208).

    Check-then-write cannot be made atomic against GitHub's status API: the head can move, or
    a second claimant can arrive, between this read and the POST that follows it, and no single
    call does both. This narrows the window; it does not close it. What it removes is the long
    window this script used to have, where the head was read once, the decision was made from
    that read, and a success could be posted on a sha that had already stopped being the head
    (issue 208).
    """
    if len(prs) != 1:
        return None, ""
    try:
        now = live_head(prs[0], api_fn=api_fn)
    except PublishError:
        return "error", "the head could not be re-read before publishing"
    if not isinstance(now, str) or not SHA40.match(now.lower()):
        return "error", "the head could not be re-read before publishing"
    if now.lower() != (decided_head or "").lower():
        return "failure", "head moved before the status was posted (%s)" % short(now.lower())
    try:
        claimants = open_prs_for(now.lower(), api_fn=api_fn)
    except PublishError:
        return "error", "the claimants could not be re-read before publishing"
    if not claimants:
        return "failure", "no open pull request holds %s" % short(now.lower())
    if claimants != [str(prs[0])]:
        return "failure", "head now claimed by #%s" % ", #".join(claimants)
    return None, ""


def resolve_event(event, api_fn=None):
    """(pull requests, head) this run is about, from the event alone.

    `event` is the workflow payload with an "event_name" key added by the caller. Pure
    apart from the one API fallback a push event needs. It never guesses a closed pull
    request: a closed one is reached through the number the event names, never through a
    lookup by head.
    """
    name = event.get("event_name") or ""
    if name == "issue_comment":
        number = (event.get("issue") or {}).get("number")
        return ([str(number)] if number is not None else []), ""
    if name == "workflow_dispatch":
        # Only a canonical number is accepted. The workflow's concurrency group is built from
        # this input as typed and a GitHub expression cannot trim it, so a padded number would
        # resolve to a pull request here while grouping somewhere else: two groups for one
        # pull request, where a later run cannot cancel the earlier one. Refusing the
        # noncanonical form keeps grouping and resolution the same decision, and the run
        # publishes nothing rather than guessing which pull request was meant.
        raw = str((event.get("inputs") or {}).get("pull_request") or "")
        return ([raw] if CANONICAL_NUMBER.fullmatch(raw) else []), ""
    if name == "push":
        # GitHub's push payload names the new tip `after`. There is no top-level `sha`:
        # reading one would resolve every real push to nothing.
        sha = event.get("after") or ""
        return open_prs_for(sha, api_fn=api_fn), sha
    run = event.get("workflow_run") or {}
    sha = run.get("head_sha") or ""
    numbers = []
    for pr in run.get("pull_requests") or []:
        number = (pr or {}).get("number")
        if isinstance(number, int):
            numbers.append(str(number))
    # No lookup by head when the payload names no pull request. A `workflow_run` carries a
    # token with `statuses: write` even when the workflow it followed did not, so "a run from
    # a fork cannot write here" is not a claim this code can support. The event is therefore
    # decided as "no pull request is involved", which publishes nothing and exits 0, and the
    # workflow's publish step is skipped for the same reason (8 December audit of this change).
    return sorted(set(numbers), key=lambda n: (len(n), n)), sha


def evaluate(prs, head, gate_exit=None, gate_head=None, api_fn=None):
    """What this run decides for a known set of pull requests. Publishes nothing.

    Returns {"prs", "head", "state", "detail", "publish"}. `publish` says whether a status
    may be attached to `head`; `state` is success, failure or error when it may, and None
    when there is nothing to publish and nothing went wrong.
    """
    prs = [str(p) for p in prs]
    out = {"prs": prs, "head": head if isinstance(head, str) else "",
           "state": None, "detail": "", "publish": False}
    if len(prs) > 1:
        # More than one pull request on one head is ambiguous, and ambiguous is not success.
        out.update(state="failure", detail="head shared by #%s" % ", #".join(prs),
                   publish=bool(SHA40.match((out["head"] or "").lower())))
        if not out["publish"]:
            out.update(state=None, detail="several pull requests and no head to publish on")
        return out
    if not prs:
        out["detail"] = "no pull request is involved in this event"
        return out
    number = prs[0]
    pr = read_pr(number, api_fn=api_fn)
    if isinstance(pr.get("head"), dict) and isinstance(pr["head"].get("sha"), str):
        out["head"] = pr["head"]["sha"]
    state = pr.get("state")
    if state == "closed":
        status, detail = decide_closed(number, out["head"], bool(pr.get("merged_at")))
        out.update(state=status, detail=detail, publish=status is not None)
        return out
    if state != "open":
        out.update(state="error", detail="#%s has no readable state" % (number,),
                   publish=bool(SHA40.match((out["head"] or "").lower())))
        if not out["publish"]:
            out.update(state=None, detail="#%s has no readable state and no head to publish on"
                       % (number,))
        return out
    claimants = open_prs_for(out["head"], api_fn=api_fn)
    status, detail = decide(gate_exit, gate_head, out["head"], shared_by=claimants, pr=number)
    out.update(state=status, detail=detail, publish=status is not None)
    return out


def evaluate_event(event, gate_exit=None, gate_head=None, api_fn=None):
    """The whole decision for one workflow event. Publishes nothing."""
    prs, head = resolve_event(event, api_fn=api_fn)
    return evaluate(prs, head, gate_exit=gate_exit, gate_head=gate_head, api_fn=api_fn)


def read_gate_head(path):
    try:
        with open(path) as f:
            return f.read().strip()
    except OSError:
        return None


def load_event(path):
    """The workflow payload, with the event name the workflow was told to run on."""
    with open(path) as f:
        event = json.load(f)
    if not isinstance(event, dict):
        raise PublishError("the event payload was not an object")
    event.setdefault("event_name", os.environ.get("GITHUB_EVENT_NAME", ""))
    return event


def publish(sha, state, description, api_fn=None):
    """One status on one commit. Returns the created status, or raises PublishError."""
    if state not in ("success", "failure", "error"):
        raise PublishError("refusing to publish the state %r" % (state,))
    if not SHA40.match((sha or "").lower()):
        raise PublishError("refusing to publish against %r, which is not a full commit SHA"
                           % (sha,))
    if len(description) > MAX_DESCRIPTION:
        description = description[:MAX_DESCRIPTION - 3] + "..."
    target = ("%s/%s/actions/runs/%s" % (SERVER, REPO, RUN_ID)) if RUN_ID else None
    payload = {"state": state, "context": CONTEXT, "description": description}
    if target:
        payload["target_url"] = target
    return (api_fn or api)("POST", "/repos/%s/statuses/%s" % (REPO, sha.lower()), payload)


def publish_check(sha, state, description, api_fn=None):
    """One completed check run on one commit, carrying the same decision as the status.

    Published beside the status rather than instead of it, so a required check exists on the
    head whatever event produced the decision. A state this function does not recognise, or a
    head that is not a full commit SHA, raises rather than guessing.
    """
    if state not in ("success", "failure", "error"):
        raise PublishError("refusing to publish the state %r" % (state,))
    if not SHA40.match((sha or "").lower()):
        raise PublishError("refusing to publish a check against %r, which is not a full commit SHA"
                           % (sha,))
    payload = {"name": CHECK_NAME, "head_sha": sha.lower(), "status": "completed",
               "conclusion": CHECK_CONCLUSION[state],
               "output": {"title": CHECK_TITLE[state], "summary": description[:60000]}}
    if RUN_ID:
        payload["details_url"] = "%s/%s/actions/runs/%s" % (SERVER, REPO, RUN_ID)
    return (api_fn or api)("POST", "/repos/%s/check-runs" % REPO, payload)


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--prs", default="",
                    help="comma-separated pull request numbers this run is about")
    ap.add_argument("--pr", default=None, help="one pull request number, as --prs would")
    ap.add_argument("--head", default="",
                    help="the head the event named, when it named one")
    ap.add_argument("--resolve-event", action="store_true",
                    help="print the pull requests this event is about for $GITHUB_OUTPUT, "
                         "then exit")
    ap.add_argument("--event-file", default=os.environ.get("GITHUB_EVENT_PATH"),
                    help="the workflow event payload (default: $GITHUB_EVENT_PATH)")
    ap.add_argument("--gate-exit", default=None,
                    help="the gate step's exit code; anything but 0 or 1 is treated as unreadable")
    ap.add_argument("--head-file", default=None,
                    help="file the gate wrote its verified head into")
    ap.add_argument("--disposition-exit", default=None,
                    help="the CodeRabbit disposition step's exit code; anything but 0 or 1 is "
                         "treated as unreadable, and a failure fails the publication")
    args = ap.parse_args(argv)

    if args.resolve_event:
        try:
            event = load_event(args.event_file)
            prs, head = resolve_event(event)
        except (OSError, ValueError, PublishError) as e:
            print("verdict status: the event could not be resolved (%s)" % (e,), file=sys.stderr)
            return 1
        print("prs=" + ",".join(prs))
        print("count=%d" % len(prs))
        print("head=" + (head or ""))
        return 0

    prs = [p.strip() for p in (args.prs or "").split(",") if p.strip()]
    if args.pr is not None and str(args.pr).strip():
        prs.append(str(args.pr).strip())
    if not prs:
        print("verdict status: no pull request was named\n")
        return 1

    gate_exit = None
    if args.gate_exit is not None and str(args.gate_exit).strip() != "":
        try:
            gate_exit = int(str(args.gate_exit).strip())
        except ValueError:
            gate_exit = None
    gate_head = read_gate_head(args.head_file) if args.head_file else None
    # The disposition step is the other half of the same precondition: a head carrying a finding
    # with nothing written about it is not a head a verdict may clear. It is folded into the gate's
    # exit code here, in the code that is tested, rather than in the workflow's shell, so the two
    # cannot drift apart: an unreadable disposition result makes the whole decision unreadable, and
    # a failed one makes it a failure.
    if args.disposition_exit is not None and str(args.disposition_exit).strip() != "":
        try:
            disposition_exit = int(str(args.disposition_exit).strip())
        except ValueError:
            gate_exit = None
        else:
            if disposition_exit != 0:
                gate_exit = 1

    named = "#" + ", #".join(prs)
    try:
        result = evaluate(prs, args.head, gate_exit=gate_exit, gate_head=gate_head)
    except PublishError as e:
        # Nothing to attach a status to. Publishing nothing keeps a required check
        # blocked, which is the fail-closed direction.
        print("verdict status: NOT PUBLISHED for %s. %s\n" % (named, e))
        return 1

    if not result["publish"]:
        # A designed no-op: nothing about this event carries a head that may be decided.
        print("verdict status: NOT PUBLISHED for %s. %s\n" % (named, result["detail"]))
        return 0

    if result["state"] == "success":
        # The last read before the write. A success decided on a head that has since moved is
        # downgraded here rather than posted: see recheck_head for why this narrows the window
        # instead of closing it.
        state, detail = recheck_head(prs, result["head"])
        if state is not None:
            result.update(state=state, detail=detail)

    try:
        publish(result["head"], result["state"], result["detail"])
    except PublishError as e:
        print("verdict status: NOT PUBLISHED for %s at %s. %s\n"
              % (named, short(result["head"]), e))
        return 1

    # The same decision as a check run on the same head. It is published after the status so a
    # rejected status write stops here, and a rejected check write exits non-zero: the required
    # check is then missing on that head, which blocks the merge rather than passing it.
    try:
        publish_check(result["head"], result["state"], result["detail"])
    except PublishError as e:
        print("verdict status: the status was published but the %s check was not, for %s at %s. %s\n"
              % (CHECK_NAME, named, short(result["head"]), e))
        return 1

    print("verdict status: published %s on %s for %s (%s), context %s and check %s.\n"
          % (result["state"], short(result["head"]), named, result["detail"], CONTEXT, CHECK_NAME))
    return 0


if __name__ == "__main__":
    sys.exit(main())
