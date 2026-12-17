#!/usr/bin/env python3
"""Hold the states ci/pr-agent-review-present.py reports, without a network.

The script is advisory, so the thing worth testing is not that it can block anything (it cannot)
but that each state it prints follows from the input it names: a run still going, a run that
failed, no run at all, findings with an answer, findings without one, and the reviewer answering
itself, which is not a decision of ours.
"""
import importlib.util
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
SPEC = importlib.util.spec_from_file_location(
    "pr_agent_review_present", os.path.join(HERE, "pr-agent-review-present.py"))
G = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(G)

results = []


def check(name, ok, detail=""):
    results.append((name, bool(ok)))
    print("%-4s %s%s" % ("ok" if ok else "FAIL", name, ("  [%s]" % detail) if detail and not ok else ""))


def run(conclusion, status="completed"):
    return {"path": G.WORKFLOW_PATH, "status": status, "conclusion": conclusion}


def finding(cid):
    return {"id": cid, "body": "a finding\n<!-- %s: abc -->" % G.MARKER}


def main():
    state, _ = G.decide([run(None, status="in_progress")], [], set(), [])
    check("a run still going is in progress", state == "ABSENT-IN-PROGRESS", state)

    state, _ = G.decide([run("success"), run(None, status="in_progress")], [], set(), [])
    check("a completed success is not hidden by a run still going", state == "PRESENT", state)

    state, _ = G.decide([run("failure")], [], set(), [])
    check("a failed run is reported as failed", state == "ABSENT-FAILED", state)

    state, _ = G.decide([], [], set(), [])
    check("no run at all is reported as not run", state == "ABSENT-NOT-RUN", state)

    state, _ = G.decide([run("success")], [], set(), [])
    check("a successful run with no findings is present", state == "PRESENT", state)

    state, detail = G.decide([run("success")], [finding(11)], set(), [])
    check("a finding with no answer is reported open", state == "FINDINGS-OPEN", state)
    check("the open finding is named", "11" in detail, detail)

    state, _ = G.decide([run("success")], [finding(11)], {11}, [])
    check("a finding answered on its thread is dispositioned", state == "PRESENT", state)

    state, _ = G.decide([run("success")], [finding(12)], set(),
                        [("iammohammedashraf", "answered in 12 above")])
    check("a finding named in a conversation comment is dispositioned", state == "PRESENT", state)

    state, _ = G.decide([run("success")], [finding(13)], set(),
                        [(G.BOT, "13 is answered by the bot itself")])
    check("the reviewer answering itself is not a disposition", state == "FINDINGS-OPEN", state)

    state, _ = G.decide([run("success")], [finding(14)], set(),
                        [("iammohammedashraf", "answered in 140 above")])
    check("a longer number does not answer a shorter one", state == "FINDINGS-OPEN", state)

    failed = [r for r in results if not r[1]]
    print("\n%d checks, %d failed" % (len(results), len(failed)))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
