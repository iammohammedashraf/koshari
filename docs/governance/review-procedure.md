# The independent review, as it is actually run

Status: in force. This describes the procedure, not a ruling. The gate itself is D-002, D-009 and D-012.

Every pull request gets one independent review, and the merge waits for it. The reviewer is Gemini through Google AI Studio, in the browser profile that is already signed in there (config-h); D-027 allows another Gemini model on the same route when the preferred one is rate-limited, and the model used is recorded with the verdict. CodeRabbit is not part of this gate.

The review is one prompt in a new AI Studio chat, and it is built from two parts: a pack written for that pull request, and the unified diff from the merge base of `main` and the head to the head (`git diff $(git merge-base origin/main <head>) <head>`). The merge base rather than `origin/main..<head>`, because a two-dot range against a `main` that has moved shows those later commits as reverse changes and can read as deletions that the merge would not make. The pack says what the repository is, what the change claims, which constraints it must respect, what to judge, and the exact answer form. The claims are the substance: each one is a sentence the reviewer can check against the diff, so a claim that is not true in the code is the finding. The diff is pasted after the pack, split into parts when it is long, into the chat's input box, and sent once.

The answer form is fixed and is the only thing accepted:

```
VERDICT: APPROVE or REJECT
HEAD: <the full 40-character head SHA, copied from the pack>
FINDINGS: one short line per finding, or "none"
```

The full head SHA is written into the pack before it is sent, so the verdict names the commit it judges and a short SHA is never accepted. The verdict is then posted as a comment on the pull request, quoting the three lines verbatim and naming the head again in the comment body, so the record on the PR is tied to that commit and not to the branch. Any further commit moves the head and needs a fresh review; an earlier verdict is evidence for the head it names and for nothing else.

Three things are checked before the verdict is used: that the verdict reads APPROVE, that the head in the verdict is the head being merged, character for character, and that every required check on that head is green. A REJECT, or a verdict naming any other commit, ends the attempt: the change is amended and reviewed again. The merge is then pinned to that head, and the changed files are read back from `main` afterwards.

## A pull request is not open until it is tracked and gated

Opening a pull request is not the same as putting it under review. A pull request counts as open only when a todo tracks it and its gate is queued: CodeRabbit's first pass, then the independent review on the exact head. Anything found open without that is gated or closed the same day it is found, rather than left to wait.

The rule exists because of what happened without it. Two pull requests recording Director entries sat open from one morning to the next with no verdict and no owner, and by the time they were read the decision log had moved past their entry numbers, so they could not land as they stood and had to be rebuilt. Nothing about them was hard to review; nobody was carrying them.

A separate sweep now reads the open pull requests twice a day and reports any that are untracked or ungated, so a pull request that slips surfaces instead of sitting quietly. The sweep reports gaps to the main agent; it does not approve, merge or close anything itself, and it does not replace the review.
