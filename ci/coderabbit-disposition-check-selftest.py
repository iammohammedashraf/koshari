#!/usr/bin/env python3
"""Self-test for ci/coderabbit-disposition-check.py.

The check decides whether a verdict may be requested, so its states have to
discriminate rather than merely print. This proves four things, each from a
stubbed API so no network and no pull request is involved:

  * an open thread with nothing written is reported as OPEN-NO-WORDS, carries the
    last author in it, and fails the run;
  * a thread CodeRabbit resolved itself with nothing written is reported as
    RESOLVED-NO-WORDS, carries the last author too, and fails the run, because a
    thread the bot closed is not a decision we made;
  * a finding answered by a reply on its own thread is neither state, and the run
    passes;
  * a head that moved while the run was reading it is HEAD-MOVED and fails, so one
    run cannot report a scan of one head beside a verdict for its successor.

The last author is printed in both failing states, not one: a reader has to be
able to see whose word closed a thread, and a state that drops the field asks the
reader to guess.

Run: python3 ci/coderabbit-disposition-check-selftest.py
"""

import importlib.util
import pathlib
import sys

HERE = pathlib.Path(__file__).resolve().parent
CHECKER = HERE / "coderabbit-disposition-check.py"

HEAD = "a" * 40
OTHER = "b" * 40
OURS = "iammohammedashraf"
FINDING = 100


def load_checker():
    spec = importlib.util.spec_from_file_location("coderabbit_disposition_check", CHECKER)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def stub(mod, head=HEAD, threads=None, replies=(), conversation=(), move_to=None,
         announced_only=False, payload=None):
    """Replace the API with fixed data, and return nothing: the data is the argument.

    `move_to` is a push that lands during collection: the GraphQL thread read sets
    the live head to it, which is the shape the early head read could not see.
    """
    state = {"head": head}
    threads = {FINDING: (False, mod.BOT)} if threads is None else threads
    reviews = [{"id": 1, "user": {"login": mod.BOT}, "commit_id": HEAD, "body": ""}]
    comments = [{
        "id": FINDING,
        "user": {"login": mod.BOT},
        "commit_id": HEAD,
        "path": "docs/governance/review-procedure.md",
        "line": 81,
        "pull_request_review_id": 1,
        "in_reply_to_id": None,
    }]
    comments.extend(replies)
    if announced_only:
        # A review that announces an inline comment and returns none: the state that
        # must never be counted clean, on the head being reviewed.
        reviews = [{"id": 2, "user": {"login": mod.BOT}, "commit_id": HEAD,
                    "body": "**1 actionable comment inline**"}]
        comments = []

    def all_pages(path, tok, params=None):
        if path.endswith("/reviews"):
            return list(reviews)
        if "/pulls/" in path and path.endswith("/comments"):
            return list(comments)
        if "/issues/" in path and path.endswith("/comments"):
            return list(conversation)
        raise AssertionError("unexpected API path in the self-test: " + path)

    def graphql(query, variables, tok):
        if move_to is not None:
            state["head"] = move_to
        return {"repository": {"pullRequest": {"reviewThreads": {
            "pageInfo": {"hasNextPage": False, "endCursor": None},
            "nodes": [
                {
                    "isResolved": resolved,
                    "root": {"nodes": [{"databaseId": cid}]},
                    "tail": {"nodes": [{"databaseId": cid, "author": {"login": author}}]},
                }
                for cid, (resolved, author) in threads.items()
            ],
        }}}}

    mod.all_pages = all_pages
    mod.graphql = graphql
    # The real current_head runs, so its refusal to classify against a head it could
    # not read is exercised rather than bypassed. `payload` is the pull-request
    # response verbatim, for the shapes that carry no head at all.
    def get_object(path, tok):
        return payload if payload is not None else {"head": {"sha": state["head"]}}

    mod.get_object = get_object


def lines_of(result):
    return "\n".join(load_checker().render(result))


CASES = []


def case(fn):
    CASES.append(fn)
    return fn


@case
def open_thread_reports_the_last_author_and_fails():
    mod = load_checker()
    stub(mod, threads={FINDING: (False, mod.BOT)})
    result = mod.run(295, "t", "o/r")
    assert len(result["undispositioned"]) == 1, result["undispositioned"]
    text = "\n".join(mod.render(result))
    line = [l for l in text.splitlines() if l.startswith("OPEN-NO-WORDS")]
    assert line, text
    assert f"last_author={mod.BOT}" in line[0], line[0]
    assert mod.fails(result) is True, "an open thread must fail the run"
    assert "RESULT: FAIL" in text, text


@case
def resolved_thread_reports_the_last_author_and_fails():
    mod = load_checker()
    stub(mod, threads={FINDING: (True, mod.BOT)})
    result = mod.run(295, "t", "o/r")
    assert len(result["resolved_no_words"]) == 1, result["resolved_no_words"]
    text = "\n".join(mod.render(result))
    line = [l for l in text.splitlines() if l.startswith("RESOLVED-NO-WORDS")]
    assert line, text
    assert f"last_author={mod.BOT}" in line[0], line[0]
    assert mod.fails(result) is True, "a thread the bot closed must fail the run"


@case
def answered_thread_passes():
    mod = load_checker()
    stub(mod, threads={FINDING: (False, mod.BOT)},
         replies=[{"id": 101, "user": {"login": OURS}, "in_reply_to_id": FINDING}])
    result = mod.run(295, "t", "o/r")
    text = "\n".join(mod.render(result))
    assert "OPEN-NO-WORDS" not in text, text
    assert "RESOLVED-NO-WORDS" not in text, text
    assert mod.fails(result) is False, "an answered finding must not fail the run"
    assert "RESULT: PASS" in text, text


@case
def a_moved_head_fails_instead_of_reporting():
    mod = load_checker()
    stub(mod, threads={FINDING: (False, mod.BOT)},
         replies=[{"id": 101, "user": {"login": OURS}, "in_reply_to_id": FINDING}])
    result = mod.run(295, "t", "o/r", expect_head=OTHER)
    text = "\n".join(mod.render(result))
    assert result["head_moved"] is True, result
    assert f"HEAD-MOVED expected={OTHER} live={HEAD}" in text, text
    assert mod.fails(result) is True, "a run whose head moved must fail"


@case
def a_bound_head_that_did_not_move_passes():
    mod = load_checker()
    stub(mod, threads={FINDING: (False, mod.BOT)},
         replies=[{"id": 101, "user": {"login": OURS}, "in_reply_to_id": FINDING}])
    result = mod.run(295, "t", "o/r", expect_head=HEAD)
    text = "\n".join(mod.render(result))
    assert result["head_moved"] is False, result
    assert "HEAD-MOVED" not in text, text
    assert mod.fails(result) is False, "a bound head that did not move must pass"


@case
def a_head_that_moves_during_collection_fails():
    mod = load_checker()
    stub(mod, threads={FINDING: (False, mod.BOT)},
         replies=[{"id": 101, "user": {"login": OURS}, "in_reply_to_id": FINDING}],
         move_to=OTHER)
    result = mod.run(295, "t", "o/r", expect_head=HEAD)
    text = "\n".join(mod.render(result))
    assert result["head"] == OTHER, f"the live head read last must be the moved one, got {result['head']}"
    assert result["head_moved"] is True, "a push during collection must be seen, not missed"
    assert f"HEAD-MOVED expected={HEAD} live={OTHER}" in text, text
    assert mod.fails(result) is True, "a run whose head moved during collection must fail"


@case
def a_review_that_announces_more_than_it_returns_fails():
    mod = load_checker()
    stub(mod, threads={}, announced_only=True)
    result = mod.run(295, "t", "o/r")
    assert len(result["unreadable"]) == 1, result["unreadable"]
    text = "\n".join(mod.render(result))
    assert "UNREADABLE review=2" in text, text
    assert mod.fails(result) is True, "an announced comment that was never returned must fail"


@case
def a_head_that_cannot_be_read_fails_instead_of_passing():
    mod = load_checker()
    stub(mod, payload={})
    try:
        mod.run(295, "t", "o/r")
    except SystemExit as exc:
        assert "could not be read" in str(exc), exc
    else:
        raise AssertionError("an unreadable head must stop the run, not classify against it")


def main():
    failed = 0
    for fn in CASES:
        try:
            fn()
        except AssertionError as exc:
            failed += 1
            print(f"FAIL: {fn.__name__}: {exc}")
        else:
            print(f"PASS: {fn.__name__}")
    print(f"{len(CASES) - failed} of {len(CASES)} case(s) passed")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
