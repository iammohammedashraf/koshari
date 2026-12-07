#!/usr/bin/env python3
"""Publish the Gemini verdict as a commit status on a pull request's exact head.

D-052: the required check has to be published by a trusted default-branch workflow that
recomputes the verdict on every verdict-comment event, and it has to fail closed. This
script owns the last step: it takes the gate's exit code and the head the gate verified,
reads the pull request's head again for itself, and publishes one status.

The only path to a success status is: the gate exited 0, and the head it verified is
still the head at publish time. Everything else - a moved head, no verdict data, a
failed gate, a state this script does not recognise - publishes failure or error. If the
pull request itself cannot be read, nothing is published at all, which for a required
check means the pull request stays blocked rather than passing on a stale status.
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
SHA40 = re.compile(r"^[0-9a-f]{40}$")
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


def open_prs_for(sha, api_fn=None):
    """Every open pull request whose head is exactly this commit."""
    if not isinstance(sha, str) or not SHA40.match(sha.lower()):
        return []
    prs = (api_fn or api)("GET", "/repos/%s/commits/%s/pulls" % (REPO, sha.lower()))
    out = []
    for pr in prs or []:
        if not isinstance(pr, dict):
            continue
        head = ((pr or {}).get("head") or {}).get("sha")
        if pr.get("state") == "open" and isinstance(head, str) and head.lower() == sha.lower():
            out.append(str(pr.get("number")))
    return out


def decide(gate_exit, gate_head, live_head, shared_by=None):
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
        return "failure", "head shared by #%s" % ", #".join(shared_by)
    if not isinstance(gate_exit, int) or gate_exit not in (0, 1):
        return "error", "no readable verdict for %s" % short(live_head)
    if not isinstance(gate_head, str) or not SHA40.match(gate_head.lower()):
        return "error", "no verified head for %s" % short(live_head)
    gate_head = gate_head.lower()
    if gate_head != live_head:
        return "error", "head moved while the verdict was checked (%s)" % short(live_head)
    if gate_exit == 0:
        return "success", "approved at %s" % short(live_head)
    return "failure", "no current approval at %s" % short(live_head)


def read_gate_head(path):
    try:
        with open(path) as f:
            return f.read().strip()
    except OSError:
        return None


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


def resolve_pr(sha, api_fn=None):
    """The open pull request whose head is exactly this commit, or "".

    A push carries no pull request in its payload. This finds the one it belongs to, and only
    when the commit is that pull request's current head: a commit that is merely in a branch's
    history must not cause a status to be published on it.
    """
    if not isinstance(sha, str) or not SHA40.match(sha.lower()):
        return ""
    prs = (api_fn or api)("GET", "/repos/%s/commits/%s/pulls" % (REPO, sha.lower()))
    for pr in prs or []:
        head = ((pr or {}).get("head") or {}).get("sha")
        if pr.get("state") == "open" and isinstance(head, str) and head.lower() == sha.lower():
            return str(pr.get("number"))
    return ""


def live_head(number, api_fn=None):
    pr = (api_fn or api)("GET", "/repos/%s/pulls/%d" % (REPO, number))
    head = ((pr or {}).get("head") or {}).get("sha")
    return head if isinstance(head, str) else ""


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--pr", type=int)
    ap.add_argument("--resolve-pr", default=None, metavar="SHA",
                    help="print the open pull request whose head is this commit, then exit")
    ap.add_argument("--gate-exit", default=None,
                    help="the gate step's exit code; anything but 0 or 1 is treated as unreadable")
    ap.add_argument("--head-file", default=None,
                    help="file the gate wrote its verified head into")
    args = ap.parse_args(argv)

    if args.resolve_pr is not None:
        try:
            print(resolve_pr(args.resolve_pr))
        except PublishError as e:
            print("verdict status: the pull request for %s could not be resolved (%s)"
                  % (short(args.resolve_pr), e))
            return 1
        return 0

    if args.pr is None:
        print("verdict status: no pull request was named")
        return 1

    gate_exit = None
    if args.gate_exit is not None:
        try:
            gate_exit = int(args.gate_exit)
        except ValueError:
            gate_exit = None
    gate_head = read_gate_head(args.head_file) if args.head_file else None

    try:
        head = live_head(args.pr)
    except PublishError as e:
        # The head is unknown, so there is nothing to attach a status to. Publishing nothing
        # keeps a required check blocked, which is the fail-closed direction.
        print("verdict status: NOT PUBLISHED for #%s. %s\n" % (args.pr, e))
        return 1

    try:
        shared = open_prs_for(head)
    except PublishError as e:
        # The head is known and a status may already be standing on it. A sharing lookup that
        # could not be read is published as an error against that head rather than swallowed:
        # publishing nothing here leaves an earlier success green on a head whose approval may
        # have been withdrawn, which is the opposite of failing closed. If even that write
        # fails, nothing is published and the previous status stands, which the run reports.
        try:
            publish(head, "error", "the shared-head check could not be read")
        except PublishError as publish_error:
            print("verdict status: NOT PUBLISHED for #%s at %s. %s\n"
                  % (args.pr, short(head), publish_error))
            return 1
        print("verdict status: published error on %s for #%s: the shared-head check failed (%s).\n"
              % (short(head), args.pr, e))
        return 1

    state, detail = decide(gate_exit, gate_head, head, shared_by=shared)
    if state is None:
        print("verdict status: NOT PUBLISHED for #%s. %s\n" % (args.pr, detail))
        return 1

    try:
        publish(head, state, detail)
    except PublishError as e:
        print("verdict status: NOT PUBLISHED for #%s at %s. %s\n" % (args.pr, short(head), e))
        return 1

    print("verdict status: published %s on %s for #%s (%s), context %s.\n"
          % (state, short(head), args.pr, detail, CONTEXT))
    return 0


if __name__ == "__main__":
    sys.exit(main())
