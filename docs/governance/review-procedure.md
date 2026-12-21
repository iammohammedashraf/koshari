# The separate authenticated exact-head verdict, as it is actually run

Status: in force. This describes the procedure, not a ruling. The gate itself is D-002, D-009 and D-012.

**This file is not append-only.** The append-only rule governs `decisions.md` and `operational-decisions.md`; it does not govern this procedure, and `docs/governance/` as a whole is not append-only either. Editing a paragraph of this file in place is a normal change, and a review that rejects a change for doing so is applying a rule that does not exist. Mohamed Ashraf ruled that as Owner on 7 December 2026, after a review of pull request 182 rejected it on exactly that ground. The ruling is recorded here rather than only in the thread so the next reviewer meets it before meeting the mistake.

Every pull request gets one separate authenticated verdict on its exact head, and the merge waits for it. The verdict is produced by Gemini through Google AI Studio, in the browser profile that is already signed in there (config-h), and D-027 allows another Gemini model on the same route when the preferred one is rate-limited. The `Model:` line in the verdict is the reviewer's own attestation of the selector it ran under, not proof of which model served the request, and this repository does not claim otherwise. CodeRabbit is not part of this gate.

The review is one prompt in a new AI Studio chat, and it is built from two parts: a pack written for that pull request, and the unified diff from the merge base of the pull request's own target base branch and the head to the head. The base is the branch the pull request names, read from the pull request (`base.ref`), and never assumed to be `main`: `main` is the default branch, and a pull request into any other branch is reviewed against that branch. It is fetched first, and the diff is `git diff $(git merge-base origin/<base-ref> <head>) <head>`. The merge base rather than `origin/<base-ref>..<head>`, because a two-dot range against a base that has moved shows those later commits as reverse changes and can read as deletions that the merge would not make. The pack says what the repository is, what the change claims, which constraints it must respect, what to judge, and the exact answer form. The claims are the substance: each one is a sentence the reviewer can check against the diff, so a claim that is not true in the code is the finding. The diff is pasted after the pack, split into parts when it is long, into the chat's input box, and sent once.

The answer form is fixed and is the only thing accepted:

```
VERDICT: APPROVE or REJECT
HEAD: <the full 40-character head SHA, copied from the pack>
BASE: <the full 40-character base commit, copied from the pack>
MERGE-BASE: <the full 40-character merge base, copied from the pack>
DIFF-SHA256: <the identity of the change set, copied from the pack>
FINDINGS: one short line per finding, or "none"
```

The head, the base, the merge base and the diff identity are printed together by `python3 ci/gemini-verdict-check.py --print-scope --pr <number>`, which reads the pull request once and emits one complete fenced block from that snapshot: the four SHAs are already in it, and only `VERDICT`, `Model` and `FINDINGS` are left for the reviewer, so the full head SHA is in the block before the pack is sent and a short SHA is never accepted. Because the head and the change set come from the same response and from comparisons anchored on its immutable SHAs, they cannot describe two different states of the same pull request, and a head supplied from a later response or a local branch name cannot be paired with an earlier digest. That is the same code the gate validates with, so the value written into the pack and the value checked against the live base cannot drift apart. If any part of the snapshot or of a comparison cannot be read, the command prints no block at all and exits unsuccessfully; a block copied with its placeholders still in place reads as `INVALID` rather than as an approval. The verdict is then posted as a comment on the pull request, carrying that block with the reviewer's own lines filled in and the head named again in the comment body, so the record on the PR is tied to that commit and not to the branch. Any further commit moves the head and needs a fresh review; an earlier verdict is evidence for the head it names and for nothing else.

The comment carries the verdict inside a fenced code block, and the checker reads it there and nowhere else. `ci/gemini-verdict-check.py` collects the `VERDICT` and `HEAD` keys only from inside a fence, using the `FENCE` pattern near the top of that file: three backticks, an optional language word, a newline, the block, and a closing three backticks. It also requires a `Model` line naming the approved model, so a comment written as plain text parses as no verdict at all. It is dropped before classification: it can never be read as an approval, and it does not appear as an INVALID verdict either, because it is not a verdict. What it does not do is block anything, so a plain-text verdict looks like a verdict on the page and leaves the pull request with none. The strictness is deliberate: a parser that also accepted loose lines would let a quoted template, or an example pasted out of this page, be read as an approval. The comment carries the verdict inside a fenced code block, and the checker reads it there and nowhere else. `ci/gemini-verdict-check.py` collects the `VERDICT` and `HEAD` keys only from inside a fence, using the `FENCE` pattern near the top of that file: three backticks, an optional language word, a newline, the block, and a closing three backticks. It also requires a `Model` line naming the approved model, so a comment written as plain text parses as no verdict at all. It is dropped before classification: it can never be read as an approval, and it does not appear as an INVALID verdict either, because it is not a verdict. What it does not do is block anything, so a plain-text verdict looks like a verdict on the page and leaves the pull request with none. The strictness is deliberate: a parser that also accepted loose lines would let a quoted template, or an example pasted out of this page, be read as an approval. The posted comment therefore opens with `Instinct -`, and the verdict block inside it looks like this:

```text
VERDICT: APPROVE
HEAD: 65649e332486cb6c915872247adde3ab4dfc8c4f
BASE: ab86f809fb105beacfa9d2132ee27bb52426f77f
MERGE-BASE: 7c73632c2d4a1f3e5b6c7d8e9f0a1b2c3d4e5f60
DIFF-SHA256: 9f2c0b7a1d3e4f5061728394a5b6c7d8e9f0a1b2c3d4e5f60718293a4b5c6d7e
Model: gemini-3.5-flash-lite
FINDINGS: none
```

The model line sits above `FINDINGS:` on purpose. The findings text runs from the `FINDINGS:` line to the end of the fence, so a model line placed after it becomes part of the findings and a no-findings verdict reads as though it carried one.

Two verdicts on this repository were posted as plain text and read as no verdict at all until they were corrected in place (pull requests 185 and 182, 7 December 2026). The comment looked right on the page, and only the checker could tell. The fence is the difference between a verdict a person can read and a verdict the gate can use.

Six things are checked before the verdict is used: that the verdict reads APPROVE; that the head in the verdict is the head being merged, character for character; that the base it names is a commit the base branch contains; that the merge base it names is the merge base of the live base and that head; that the diff identity it names is the identity of the change set between those two commits; and that every required check on that head is green. A REJECT, or a verdict naming any other commit, ends the attempt: the change is amended and reviewed again, except where the findings are demonstrably a misreading, which the section below on a rejection founded on a misreading governs. The merge is then pinned to that head, and the changed files are read back from `main` afterwards.

## The verdict comment records an answer, and who may write it

The comment carries the model's answer. The person who implemented the change never writes the verdict, and posting a verdict that was not obtained is a false record rather than a shortcut. The checker validates shape, head, model line and author, and it cannot establish authorship, so a comment written by hand in the right shape passes it: the rule is procedural because the check cannot carry it.
Every comment that carries words and is posted from the Director's account opens with "Director -", and every comment that carries words and is posted from the Owner's account on Instinct's behalf opens with "Instinct -". The prefix is attribution, not proof: it records which account a comment was posted from and who it speaks for, and it does not narrow or replace the Director's instruction that the login alone does not establish authorship. An approval that carries no body is identified by the account that gave it and is unaffected by this rule; if reviewagent1 ever writes a body, it opens "Instinct -" like any other Instinct comment. The rule runs from D-062 forward: it governs comments posted after that entry, and a comment already posted stands on the account it was posted from and on the record that carries it, not on this rule. The four points D-062 put to the Director are settled in D-065. A comment that carries a body and omits the prefix is not a formal Director ruling or an Instinct verdict or ruling; it may still carry discussion, status or evidence. The convention covers the five repositories in the Owner's personal-account inventory and does not automatically extend to a repository outside it. An unprefixed comment from the shared Owner/Instinct account is unattributed: the login alone does not establish whose words they are, and it is not read as a formal Owner decision, an Instinct verdict or an Instinct ruling. Where the Owner writes personally from that shared account his comment opens "Owner -", and Instinct's comments continue to open "Instinct -". The canonical form is the speaker label, one ASCII hyphen-minus and one space: "Director -", "Instinct -", "Owner -". An em dash is not the canonical form for a comment posted after this ruling is recorded, and no comment already posted is reclassified by it.

The block carries `Model:` as the selector that was configured for the run, because that is the only thing the person posting can attest to. The answer's own model line goes immediately below the block, verbatim, labelled as the answer's claim. Neither line proves which model served the request, and the section below on the model line is why.

## A rejection founded on a misreading

A rejection whose findings are demonstrably a misreading may be re-attempted once, on the same head, with a pack that removes the ambiguity the reviewer fell into and with the reason recorded on the pull request. This is the one exception to the rule above that a REJECT ends the attempt, and it is Instinct's ruling of 7 December 2026 under D-051, recorded on pull request 186 at comment 7476592967. The head does not move, and the code is not changed to please a reviewer that misread it. A second rejection from the same reviewer on the same head stops the attempt and goes to the Director, whatever its reason. The hatch exists so that a misreading costs one cycle rather than a change, and it cannot be walked through twice.

Where a decision entry summarises this condition as the verdict "naming" the head, D-051's merge note does, it is read as an APPROVE naming that head and nothing less: D-052 states the operative rule, a rejection that names the head does not meet the condition, and no decision entry's wording is edited to say so. The clarification is recorded here because the merge condition lives here (CodeRabbit finding on PR 182, comment 7475515510).

## A pull request is not open until it is tracked and gated

Opening a pull request is not the same as putting it under review. A pull request counts as open only when a todo tracks it and its gate is queued: CodeRabbit's first pass, then the separate authenticated verdict on the exact head. Anything found open without that is gated or closed the same day it is found, rather than left to wait.

The rule exists because of what happened without it. Two pull requests recording Director entries sat open from one morning to the next with no verdict and no owner, and by the time they were read the decision log had moved past their entry numbers, so they could not land as they stood and had to be rebuilt. Nothing about them was hard to review; nobody was carrying them.

A separate sweep now reads the open pull requests twice a day and reports any that are untracked or ungated, so a pull request that slips surfaces instead of sitting quietly. The sweep reports gaps to the main agent; it does not approve, merge or close anything itself, and it does not replace the review.

## CodeRabbit's findings are triaged before the verdict

Since D-050 (the Owner's promotion of CodeRabbit, 7 December 2026) the triage below is a precondition for the exact-head verdict, not a duty that runs alongside it: a verdict is not asked for until every CodeRabbit finding on the pull request is dispositioned on the pull request itself. What the promotion does not change: CodeRabbit's check is not a required check and stays outside the merge gate mechanically, and no finding can block a merge by itself. What blocks is the absence of a disposition. The position is reassessed when its trial ends, because a required check from a vendor that stops reviewing would block every pull request.

The sequence, run in this order (D-035):

1. Automatic review is enabled in `.coderabbit.yaml` since 8 December 2026, which sets `auto_review.enabled: true` and `auto_incremental_review: true`. **Corrected on 17 December 2026:** the file being on is not the same as a pass arriving. The integration answers a pull request with "This repository does not receive automatic reviews because it has fewer than 10 stars" and completes its check as `skipped`, so a pull request gets no first pass on its own and the hand request below is what produces one. The earlier claim in this paragraph, that a pull request gets its first pass without anyone asking, was wrong about what the switch delivers here.

 Before that the switch was off and this step was a hand request with `@coderabbitai review`, on the reasoning that a head is pushed several times before it is ready. That reasoning did not survive contact with the triage D-035 requires: a skipped pass is not a pass, so with the switch off there was nothing to triage on a new pull request and no evidence a reader could check. The hand request D-035 requires stays required: `@coderabbitai review` is still requested on every substantive pull request, and the automatic pass is additional to it, not a replacement. Two reasons, and neither is a preference. D-035's requirement is a decision, so only a decision changes it, and nothing in this change changes it. And an automatic pass can pause after a number of reviewed commits on one pull request, which leaves a later head with no pass at all, so the hand request is what guarantees there is a review to triage. A missing pass blocks the merge. The rule is the Owner's instruction of 7 December 2026 at 22:02 - no new code is added without a complete review and approval of the review that was taken - together with the precondition set out below: the verdict is not asked for until the pass is complete and every finding dispositioned, and a merge needs the verdict. The rule's source is the Owner's instruction of 7 December 2026 at 22:02 (Telegram message 75326138), narrowed at 22:04 (75333471) and closed at 22:05 (75339295), together with this procedure. The decision entry recording it is D-058, which is on `main`. Where the head's diff contains no file CodeRabbit reviews, the complete pass is the integration's own check completing as `Review completed` with no findings, and a `skipped` check is still a missing pass; without that clause a change of only excluded files could never satisfy this rule. A pass that never publishes is still recorded as an absence on the head, but the absence explains why the merge waited; it is not a substitute for the pass. `@coderabbitai full review` still forces a pass on a head an earlier pass has already seen. **Changed on 16 December 2026:** the Owner reserved CodeRabbit for important changes, because the free plan allows one review per hour per repository and the repository is under ten stars, so a pass is also a manual request. The hand request is therefore made on important changes only, and a pull request that carries no pass says so plainly in its body and gives the reason, so the absence is a written decision on the pull request rather than a gap a reader has to infer. What does not change: a pass that never ran is not a complete pass, and nothing is dispositioned from a pass that did not happen.

**Settled on 17 December 2026, and how.** The Owner reserved CodeRabbit for important changes on 16 December 2026, and automatic review does not run in this repository, so a change he has reserved out has no pass. This document also states that a missing pass blocks the merge, under D-058. The two were in conflict and the conflict was his to settle: he settled it at 09:14 on 17 December 2026 by choosing the free option, and the rule is recorded as D-095. A change that is not important may merge with the missing pass recorded on the pull request, in the body and on the head it applies to, naming what the integration returned; the pass is not waited for. On a change that is important a missing pass still blocks the merge, and a change whose classification is unclear is treated as important, because the cost of the extra hour is a review and the cost of the wrong way round is code merged with none.

2. Wait for a completed CodeRabbit result on the head you intend to review. A review that is still running is not a finding list, and a verdict taken while it runs is a verdict on a change nobody has triaged.

3. Verify every finding against the current implementation, and disposition it as accepted, rejected, deferred or superseded, with the evidence and the reason: accepted is a valid finding that is intended to be fixed in the pull request it was raised on, or, where it was raised on a pull request that has already merged, in the pull request that carries the fix, and step 5 records it as fixed once the fix is on the head that was reviewed, rejected is not a defect or not applicable with the reason saying why, deferred is a real finding left for separate work with the reason naming what it waits on and where that work is tracked, and superseded is one whose code or decision a later change replaced, with the reason naming that change and the head or entry that replaced it.

4. Fix the accepted material findings and request another CodeRabbit review against the updated head. Repeat until the completed review on the head you intend to review raises nothing left undispositioned.

5. Record the finding-disposition record on the pull request and the exact reviewed head SHA: for each finding the source tool and its original severity, the head and the file or location, the scenario and the evidence that separates a confirmed defect from a speculative risk, the disposition and its reason, the fix and regression test where it was accepted, and what verified the resolution and against which head. An accepted finding is recorded as fixed once the fix is on the head that was reviewed.

6. Only then request the exact-head verdict, and name in that request the head the completed CodeRabbit review covered.

The disposition is checked mechanically before the verdict is requested, so that it cannot be answered from a message or a memory. `python3 ci/coderabbit-disposition-check.py --pr <number>` reads the pull request from the API: every CodeRabbit review on it, every inline comment the bot opened, every reply by `in_reply_to_id`, and every conversation comment by an author other than the bot. A finding is disposed only by a reply on its own thread, or by its id appearing as a whole token in a conversation comment on the pull request written by an author other than the bot. Inline replies are not searched for ids: an id written on another finding's thread does not count, so the id belongs in a conversation comment or in the reply on the finding's own thread. Any reply by an author other than the bot counts, whatever its content, because the check reads who replied and not what was said: the reply is where the decision has to be written, and a one-word reply clears the check without recording one. A record written under the earlier procedure, which identified a finding by its source, head and location and not by its id, is not read by the check. The remedy needs no push and no new verdict: add the finding's id to a conversation comment, or reply on the finding's own thread, and re-run the gate. Everything else is printed with its head, path and line in one of two states, and the command exits non-zero on either: resolved with nothing written, which is what a thread CodeRabbit resolved on its own looks like and is not a decision we made, or open with nothing written. The API does not record who resolved a thread, so the last author in it is printed beside the state and a reader can see whose word closed it. It also prints, and never counts clean, a review that announces more inline comments than it returns. That review fails the run when it is on the head being reviewed; when the head has since moved it is printed as a note naming its head and does not fail, because a review on a superseded head cannot be dispositioned against the head being reviewed, and failing on it would block that pull request for good. The note is the record of it, and it is not counted as clean either. It runs as a step in the verdict gate's `verdict-present` job, before the verdict is looked for, so a head with an undispositioned finding shows a red gate. That job runs on the push, which is before CodeRabbit's pass on the new head can have raised anything, so the gate is re-run after the triage and before the verdict is requested, and the re-run is what the disposition step is read from. A green gate from before the pass says nothing about the findings that pass raised. The step is dispatched for the head its run was triggered on and reads the pull request's head after it has collected the history, failing when the two differ, so a push during collection is a run to be repeated rather than a result. That binds the disposition step and not the verdict step, which reads the live head again: if the head moves between the two reads, the run's result belongs to the head it was triggered for, and the new head gets its own run from its own push. This paragraph and the check it describes are authorised by D-087; the record-location paragraph above it is authorised by D-086, and the two are separate changes that travel in one branch. That job is not in the required-check set, so the step reports rather than blocks a merge by itself: what makes it a precondition is this paragraph and the merger not merging on a red gate.

What the check cannot do, stated here so a green run is not read as more than it is. It answers whether a finding is undispositioned now, not whether it was when a pull request merged, so a finding answered after the merge reads as disposed. It cannot see a finding the review places outside the diff, because those carry no comment id. It cannot tell a comment CodeRabbit withheld from one it later deleted. And it treats an id mentioned in a comment as a disposition even where that comment only discusses it, which is why the reply on the thread remains the form that carries weight.

### Where a skipped, capped or partial pass is recorded

A review that was skipped, rate-limited or cut short is not a pass, and the merge stays blocked under D-058 until a complete pass exists on the exact head. D-084 makes that state visible rather than silent, and this paragraph says where the fact lives so that D-058 and D-084 are one rule and not two.

This paragraph is added under the pre-merge decision recorded as D-086, taken under D-042 condition 3, which directed the single record location be written here after CodeRabbit raised the conflict on pull request 289. It fixes where D-084's fact is recorded and when; it adds no check, no workflow and no condition a merge must meet beyond the one D-058 already sets.

There is one record location, and it is the pull request itself. The absence is recorded there, on the head it applies to, as a comment that names that head and what the integration returned, posted before any verdict is requested. The verdict's `FINDINGS` line repeats it whenever a verdict is taken, so a reader of the verdict sees the same statement, and it is never the only record: a skipped pass blocks the verdict under step 6 above, so the record on the pull request is what carries the fact while the merge waits, and the findings line carries it again once a verdict exists.

A pass that never publishes is recorded the same way, as an absence on the head, and the absence explains why the merge waited rather than standing in for the pass. The two gate rules D-084 adds are unaffected: one round per pull request, with what the pass raises collected and answered in a single head, and every state reported as exactly what it was.

A finding with no disposition, evidence and reason recorded is untriaged, and the record on the pull request is not complete until it has one. A thread going out of date is not evidence that a finding was fixed: it is re-checked against the current implementation, and if it still stands it stays open in the work plan or in a linked follow-up with an explicit risk statement. A credible unresolved risk to financial correctness, transaction history, data recovery, privacy or security pauses the affected merge or work and is escalated. Apart from that pause, the triage adds no merge condition: the merge gate stays exactly as it stands, which is the required checks on the exact head and Gemini's verdict on that same head, plus, for a Step 2 pull request only, D-009's additional Step 2 conditions (the ten-section report recorded, no unresolved financial-correctness blocker, no unresolved Gemini HIGH or MEDIUM with a LOW deferrable only on a documented follow-up, any Product Owner decision resolved, and a disclosed GPT pass recorded if one was performed). Other pull requests keep the general gate (Director Entry 015, D-015). A fix moves the head, so the review against the updated head comes before the Gemini verdict is taken on that head; a verdict taken earlier names the head it judged and nothing later.

A head that moves during a CodeRabbit review loses that review, so the order is push, then request, then wait (D-035, the triage order this section already runs, and the hand request it makes step 1). On this repository the bot drops a review in flight rather than finishing it on the older head: on pull request 186 a request answered "Head commit changed" because the head had moved, and a later request answered "Review triggered" and then never reached a terminal state because the head moved again. A push made while a review is running therefore costs a full cycle and leaves the newest head uncovered until another request is made. Everything the change needs goes in before the review is requested.

## The comment inventory, before a merge is dispatched

The Owner's instruction of 11 December 2026 at 00:14 (Telegram message 93331406): the failure of 10 December must not repeat, where a merge went in while CodeRabbit comments posted on the final head had not been read. The rule is therefore no longer only that findings are dispositioned before the verdict is taken. A merge is not dispatched while any CodeRabbit comment on the final head is unread or undispositioned.

This section is itself a change to a document that states what agents may do, so under D-040 it stops for the orchestrating agent before it merges, and the decision that authorises it is the orchestrating agent's under D-042 condition 3, recorded in the message that dispatches this merge.

The dispatch step, in order, on the head that will be merged:

1. The quiet window. The pass has completed on that head, and ten minutes have passed with no new comment on it. The comments are then read once more, and anything that arrived is dispositioned on its own thread before going further.
2. The inventory. Every CodeRabbit comment on that head is listed, each with one of two things: the thread and comment id where it was answered or fixed, or the reason it is not a finding. The inventory names the head sha it was taken on. A comment that appears in neither form is an unread comment, and an unread comment stops the dispatch.
3. The verdict-present status. It is green on that head, so the verdict comment names the head the inventory names.
4. The re-read, immediately before dispatch. The CodeRabbit comments on that head are read once more, because the inventory lists the comments that existed when it was taken and a comment can arrive on the same head afterwards. A comment that is not in the inventory stops the dispatch until it is answered or fixed, or given the reason it is not a finding, and the inventory is updated to include it. This is the step that closes the gap between a complete inventory and a dispatch minutes later.

The inventory is written on the pull request, in the readiness statement or as its own comment, so a reader can check it against the comments rather than take it on trust. A head that moves after the inventory is taken needs a new inventory: the previous one names a head that is no longer being merged.

What enforces this is stated plainly, because the platform does not. Branch protection is not available to this repository, and the call to read it returns 401, so no rule here is enforced by GitHub itself. This step is enforced at the dispatch step by the agent or person dispatching the merge, and afterwards by the post-merge sweep the orchestrating agent runs, which reads the comments on merged pull requests and reports any that merged with a comment unread. No workflow in this repository performs that sweep: it is a process the orchestrating agent holds, not code in this repository. Nothing in this repository claims that the repository blocks such a merge.

## The review diff is built from a fetched base

Before the pack and the diff are assembled, the repository is fetched, and the diff is built against the pull request's target base branch as it stands after that fetch: never against a local `origin/main` that may be behind, and never against `main` when the pull request targets another branch. A stale base shows changes that are already on `main` and can hide changes that were removed, so the reviewer would be judging a tree that is not the one being merged. This closes CodeRabbit finding 4813952623 on PR 104, a major finding that the procedure never required a fetch before building the diff.

## The verdict names the change it was written against

A head SHA is not a scope. The same commit reviewed against a different base, or against a base
that has since been rewritten, is a different change. Until 8 December 2026 the verdict recorded
only the head: `ci/gemini-verdict-check.py` read `VERDICT` and `HEAD` and nothing else, so a
verdict could be shown to name a commit and could not be shown to have been written against a base
at all. The Director's ruling on issue 208 (comment 7526617734, 8 December 2026) required the
parser to record and validate the base, the merge base and the diff identity before the manual
base-scope check could be called auditable.

The block carries three more lines, and each is checked against the pull request as it stands when
the gate runs:

- `BASE` is the commit the target branch was at when the pack was built. It has to be a commit
  that branch still contains. An unrelated commit landing on the base afterwards does not change
  what was reviewed, so `BASE` may be older than the tip; a commit the branch does not contain is
  a force-push, a rebase or another branch, and the verdict is not current.
- `MERGE-BASE` has to equal the merge base of the live base and the head. That is the commit the
  diff was built from.
- `DIFF-SHA256` has to equal the identity recomputed from the live base and head. The identity is
  a SHA-256 over the change set from the merge base to the head: for each file, its name, its
  status, its added and removed line counts, its blob sha and the name it had before a rename,
  sorted by name. It is computed by `ci/gemini-verdict-check.py`, which is also what validates it,
  so there is one implementation rather than two that can disagree.

A verdict that names this head but not this scope reads as `STALE SCOPE`, with the divergence
named, and the gate fails on it. The status comment shows the live base and the three values the
latest verdict names, so a reader about to merge sees both sides without opening the comment.

A verdict whose base cannot be placed on the base branch, because the lookup failed or ran out of
its budget, is a third thing and reads as `UNVERIFIED`. It is not `STALE SCOPE`: a failed request
proves nothing about the verdict, and treating it as proof let a later rejection be dropped while
an older approval stayed current (issue 233, under the Director's disposition on pull request 228 at
comment 7527612518, relayed by Mohamed and confirmed by his instruction of 8 December 2026 that it be
closed in pull request 234). It outranks the verdicts posted before it, so no
approval is shown while the verdict that decides is one that cannot be placed, and a verdict posted
after it supersedes it: a fresh `APPROVE` at the live scope clears an older one that could not be
placed, because the older verdict is no longer the one that decides. Lookups are made
only for verdicts written by an author who may write them, once per distinct base, and at most
six requests per recalculation, against a sixty-second budget. The budget bounds what counts, not
how long a request may run: each request is given only the time the budget has left as its socket
timeout, and an answer that arrives after the deadline is discarded rather than counted, so a
recalculation can overrun the deadline by however long the last read keeps making progress.
Nothing that arrives late is ever counted, and anything the budget does not cover is
`UNVERIFIED`.
A rejection is never looked up at all.

A rejection is not placed by its scope. A `REJECT` naming this head is current whatever base,
merge base or change set it names, and it is never dropped as `STALE SCOPE` or hidden behind an
older approval. The asymmetry is deliberate: a rejection can only make the status more
restrictive, so honouring one written against another base costs a fresh review, while dropping
one leaves an approval standing that a reviewer had already withdrawn. A later `APPROVE` at the
live scope still supersedes an earlier rejection, because that is a new verdict on this head
rather than an older one surviving.

The status comment is a freshness indicator and nothing more. A target branch that moves does not
move the head, so nothing recalculates it, and it can read CURRENT APPROVAL for a scope the live
base no longer produces. The merger therefore recomputes the live scope immediately before
merging, with `GITHUB_TOKEN` and `GITHUB_REPOSITORY` set to the token and the repository being
read, running `python3 ci/gemini-verdict-check.py --print-scope --pr <number>`, checks that the
verdict's `BASE` is a commit the live base still contains, compares `MERGE-BASE` and `DIFF-SHA256`
with the verdict, and stops on a mismatch or on a scope that cannot be read. `GITHUB_REPOSITORY`
takes the owner and the repository as `owner/repo`, because the command builds its API path from it
and a bare repository name makes that path invalid, and the token has to be able to read the pull
request. It never relies on the status comment alone (D-054).

What the identity does not do, stated plainly. It binds the change set the verdict names, not the
bytes pasted into the chat: it shows that a verdict was written against this change set and no
other, and it does not show that the reviewer read every line of it. A change set of 300 files or
more has no identity this can establish, because one comparison reports at most 300 files and does
not say when it truncated, so the gate fails closed there rather than digesting a partial list.

The cost, which is real. A verdict posted before this change names no scope, so it reads as
`INCOMPLETE` rather than as an approval, and every open pull request needs a fresh review under
the new form. The alternative was to keep accepting a verdict that cannot be shown to describe the
change in front of the merger, which is the defect the ruling is about.

## The status comment reports a moment, not the live head

The Gemini verdict check workflow runs on comment events only. Its `pull_request_target` trigger was removed on the Director's ruling (Koshari Project Control Room, issue 3, comment 7453691279, 6 December 2026): the trigger failed at startup on every run in this repository's configuration, and enabling it through repository Actions settings would be a security-setting change nobody authorised. The ruling authorises only the removal of that trigger and the wording needed to disclose what the removal costs.

What it costs is freshness. The status comment is recalculated when a comment is posted, edited or deleted on the pull request, and it reports the head it reads when the run executes, which can be later than the comment if a push lands in between. A push that no comment has followed does not move it, so its Current head and Checked rows are the moment the comment was written, not the branch's head now. The comment says so itself, and a fresh comment on the pull request recalculates it against the head the pull request actually has at that point, over the full comment history.

The gate does not move with it. The merge gate stays the required checks on the exact head and Gemini's verdict on that same head. The status comment was advisory until 16 December 2026, when `verdict/gemini-approval` was made a required check: a red one now blocks a merge. What it still cannot do is allow one, because the verdict itself has to be an APPROVE naming that head.

## The verdict status is recalculated on every event that can move its owner

`verdict/gemini-approval` is a commit status, and a commit status belongs to a commit, not to a pull request. That is the whole of issue 208: a success written for one pull request stays on the head after that pull request closes, and a later pull request at the same head can inherit it while its base, and so its reviewed scope, is different. Nothing in the platform prevents it, because branch protection reads the state standing on the head SHA and knows nothing about which pull request earned it.

Three rules narrow it, and they make the state correct immediately after an event rather than leaving it stale. A success is published only when the pull request the run evaluated is the only open pull request at that head and the gate passed for that same head; the status description names the owner (`approved #186 at 58250df215af`) so a reader can see whose it is. A pull request that closes without merging withdraws the approval on its head at once, in the same run, so green never outlives the pull request that earned it. And the publisher recalculates on pull request opened, reopened, synchronize, ready_for_review, converted_to_draft and closed, as well as on comment and dispatch events. A push reaches it as `synchronize` rather than as a `push` event, which is what lets every run carry a pull request number and lets one concurrency group per pull request supersede the runs before it; keying the group on the head instead left a push run in a group of its own, where a later comment run could not cancel it and its success could land last.

Those pull request events cannot run the publisher directly. A `pull_request` workflow executes the pull request's own definition, and no step that holds `statuses: write` may run from a definition a pull request can edit. So `.github/workflows/verdict-recalc.yml` exists only to run on those events and finish in seconds, holding no permission and checking nothing out, and `.github/workflows/verdict-status.yml` watches it with `workflow_run`, which runs the default branch's definition with the write token. A pull request cannot silence that by editing the trigger: an inherited status needs a byte-identical tree and therefore the same head SHA, so a changed trigger file is a different commit whose head carries no inherited status. The file is in `ci/verdict-gate-guard.sh`'s inventory as well, so changing it is visible and red.

What this does not do, stated plainly. It does not close issue 208, and it must not be read as doing so. Between a pull request opening and the recalculation's failure landing there is one publisher run, tens of seconds, and a pull request is only mergeable inside that window if all five of its own required checks are already green, which are runs that take minutes. A measured window is still a window, so the Director's ruling of 8 December 2026 (issue 208, comment 7509470045) keeps issue 208 open, kept `verdict/gemini-approval` advisory at the time of that ruling, and names a merge queue as the preferred zero-timing design once the repository is in an eligible arrangement; it is not eligible while the repository is owned by an individual account. On 16 December 2026 the Owner made that status a required check, which makes this window matter more rather than less: a reuse inside it would satisfy a required check, and the recalculation that corrects it is what has to land first. Until then this is defence in depth: it improves how quickly a stale state is corrected, and it is not the boundary that prevents the reuse. It does not stop a merge that happened before the recalculation ran; it makes the state correct immediately after. The head and the claimant set are also read again immediately before a success is posted, and a success whose head has moved, or whose head has gained a second open claimant, is published as a failure on the sha that was decided: that narrows the gap between deciding and writing rather than closing it, because check-then-write cannot be atomic against the status API. And when two open pull requests share a head, closing one withdraws the status for both, so the survivor goes red until its own next recalculation republishes its approval: loud, cheap, and the only direction that cannot produce a false success.

Three limits a reader should know, because the state on a head is only as fresh as the last run that reached it. GitHub does not run a `pull_request` workflow for a commit that carries a skip annotation, and it does not run one while the pull request has merge conflicts, so in those two states the status keeps whatever stood on the head before the event and the recalculation never happens: check the verdict on the head itself rather than trusting the state. A `synchronize` recalculates the head the pull request has now, and the status standing on the head it left is not withdrawn by that run, so a head a pull request has moved off can keep a success until another event recalculates it. And the claimant set is read from the pull requests GitHub associates with a commit, which for a commit already on the default branch returns the merged pull request rather than an inventory of open ones: a pull request into another base whose head is already on `main` reads as having no open claimant and is published as an error. That last one fails closed, which is why it is recorded here rather than answered with a paginated walk of every open pull request on every run.

## A finding on merged code is owned and dated within one business day

D-035 governs a finding on an open pull request. A finding on code that has already merged is verified against the current implementation and dispositioned within one business day of being raised or surfaced, and every accepted or deferred finding gets a named accountable owner, a linked follow-up issue or pull request, an explicit target slot and a target date (D-036, the Director's ruling of 6 December 2026, Koshari Project Control Room, issue 3, comment 7453972980). Material accepted findings take the earliest suitable engineering slot. A deferred finding states its blocker, its residual risk and the date or condition for reconsideration.

The rule exists because the findings that were already open on merged code had no owner and no date anywhere. They are now written down, one row each, at `docs/audit/2026-12-06-coderabbit-findings-backlog.md`, and that file is the index rather than a second backlog: each follow-up issue carries its own rows.

The clock is a floor for recording, not a licence to work through a risk. A credible unresolved risk to financial correctness, transaction history, data recovery, privacy or security pauses the affected work and escalates through the existing authority rules, and a due date never outranks that pause.

## Who may merge, and the two classes that keep the Owner's click

The merge gate is delegated for ordinary work (D-039). An agent may take its own pull request through to merge with no human click when all three hold: every required check is green on the exact head, the verdict names that same exact head, and the change touches nothing that guards the gate. Since D-092 those three conditions govern who may merge; the merge word itself is Main's, given inside the gate once it is honestly closed, rather than the Owner's. Four things are not decided at that level and are brought to Main: a change that alters what the user sees without the Owner's approval, anything that spends money or credits, anything irreversible, and any gate that cannot close honestly.

Two classes never merge without the Owner, however green the checks are. Anything under the workflow files, branch protection or the ruleset, because an agent able to edit CI could weaken the gate it is meant to pass. And anything touching the money arithmetic, because correct financial math is the product's core promise.

The rule that no agent approves or merges its own work is scoped, not deleted. It holds absolutely for those two classes. Everywhere else the three conditions above replace it. The required checks and the exact-head verdict are unchanged by this: nothing here weakens, removes or skips a required check, and a verdict taken before the final push names the head it judged and nothing later.

The pilot for delegated implementation runs as two changes: the workflow wiring, which edits a workflow file and therefore stops at the Owner, and a small subject change with no migrations and no CI edits, which an agent takes to merge on its own.

## What GitHub enforces, and what only this process enforces

Read from the live classic branch-protection rule on `main` on 7 December 2026, so that no sentence in this repository claims more than the platform does:

- **What GitHub stops:** a direct push to `main`, a force push, deleting the branch, and merging while a required check is failing. The required set was five checks when this was read on 7 December 2026: `verify`, `benchmark-paths`, `emulator-smoke`, `motion-paths` and `docs-verify`. It is six as of 16 December 2026, read from the live rule that morning: those five plus `verdict/gemini-approval`, so a pull request now cannot merge without a verdict naming its exact head. `verdict-present` is not in the set and is advisory. Enforcement applies to administrators and there is no bypass list.
- **What GitHub does not stop:** an unapproved merge, an agent merging its own work, a merge without a verdict, and a merge of a head that was never tested against the `main` it lands on. The required approval count is zero, and "require branches to be up to date before merging" is off, so a green head can merge after `main` has moved. Read with the line above, that count is not the whole rule: code-owner review is required, the code owner is the reviewer account, and that account approves and never opens a pull request here. In practice nothing merges without that account approving the exact head, which is the requirement that does the blocking and which a reader should not miss by reading only the count.
- **There are no repository rulesets.** The gate is classic branch protection. Where this repository says "ruleset", it means the branch-protection rule, and it should say so.

Two consequences, stated plainly. The exact-head verdict and the rule that no agent approves or merges its own work are **process controls**, held by the people and agents following this procedure, not by GitHub. And "green on the exact head" means the checks passed on that head; it does not mean the head was tested against the `main` it merges into, because nothing requires the branch to be current. When a merge follows a change to `main`, the checks on the merged result are the ones to read.

## A new screen ships a test that asserts what is drawn

Every new screen ships with at least one test that asserts what the screen draws, not only what the builder or the view model computes. A builder test cannot see a `when` in a composable that returns early, and two defects in one night lived in exactly that gap: a narrowed list that drew a count and no rows, and a screen whose test suite was green while it did not work. A behaviour fix lands the test first, and the red run is captured from CI on that head before the fix, because a test that passes before the fix proves nothing.

### The documents that state these rules stop for Instinct

A third class stops for Instinct, the orchestrating agent, before merge, and not for the Owner and not for an agent: any change to `docs/governance/`, to `decisions.md`, or to any other document that states what agents are permitted to do (D-040). Green required checks on the exact head and a verdict naming that same head are still required for such a change. They are not sufficient, and the merge waits for Instinct's decision.

The reason is a loop rather than a doubt about any particular change: an agent that writes the rule granting agents the right to merge should not then land that rule itself. The stop is Instinct's to give and is not delegated to an agent.

## The model line records what the answer claimed, not what served it

The block records the selector line, and the answer's own `MODEL:` line is recorded separately, immediately below the block and labelled as the answer's claim. The order is not a preference: the checker reads the first `Model` line in the comment, which is the one inside the block, so an answer's line placed inside the block is read as the selector and a line naming another vendor makes the verdict INVALID. The two lines are not reconciled, and neither one is evidence of which model served the request. Over three runs on one night, on the same selector `gemini-3.5-flash-lite` and the same prompt, the answer's own line came back `gemini-2.5-pro`, then `gemini-2.5-flash`, then `claude-3-5-sonnet-20241022`: three names, one selector, and one of them a different vendor. That is the evidence for this limitation, and it is why the line is kept as a claim rather than treated as proof.

What the gate rests on does not need the name to be true. It rests on an independent model having answered, on that answer approving the exact full head, and on the implementer never approving its own work. A serving-model check is not available from inside AI Studio, it is not chased here, and it is recorded as unverified rather than assumed.

## Corrections of 16 December 2026

Two statements in this document had drifted from what the repository actually enforces, and both are corrected above rather than only here.

The required set is six checks, not five: `verdict/gemini-approval` joined `verify`, `benchmark-paths`, `emulator-smoke`, `motion-paths` and `docs-verify` on 16 December 2026. It is published by `Verdict status`, a default-branch workflow that recomputes the verdict for the pull request's live head on every comment event and on every pull request lifecycle event, so the check cannot be satisfied by re-running a pull request's own workflow. The advisory `verdict-present` check is now written by that same publisher, and the job that used to write it inside the pull request's workflow has been removed, so one run holds the whole decision including the CodeRabbit disposition step. This correction is authorised by the Owner's instruction of 16 December 2026 that the verdict check be required and that it stop needing a manual re-run; the record of the gate's own changes is `docs/governance/verdict-gate-changes.md`.

CodeRabbit is reserved for important changes. The Owner's decision of 16 December 2026 narrowed the standing hand request to important changes only, because the free plan allows one review per hour per repository and the repository needs a manual trigger at all under ten stars. A pull request that carries no pass states that in its body and gives the reason, and the triage step then has nothing to disposition there. A pass that did not run is never treated as a pass that found nothing.

Two further differences were found in the same reading and are now recorded rather than left implicit. The approval rule is stated above as it actually operates: a required approval count of zero, code-owner review required, and in practice no merge without the reviewer account approving the exact head. And the delegation in D-039 is unchanged while the merge word moved: D-092, added on 16 December 2026, records that the Owner moved the merge word from himself to Main, that D-039's three conditions now govern who may merge, and the four things that still go to the Owner.

## The Model line is a declaration; the platform's statement is what gates

Ruled by Mohamed Ashraf as Owner on 20 December 2026.

Until this section, the gate required the `Model:` line to name the approved reviewer model, and read anything else as INVALID. That rule was written on the assumption that a model can say which model it is. On 20 December that assumption failed in a way the gate could not survive: three runs of one pack, on one head, on the configured selector `gemini-3.5-flash-lite`, produced three complete verdicts that each named a different model in the `Model:` line - two of them naming a model from another vendor entirely - while AI Studio's own run settings named `gemini-3.5-flash-lite` for every one of them. A field that behaves that way cannot distinguish "another model ran" from "the approved model cannot name itself", so it is not evidence about which model answered. It is a guess, and the gate was reading the guess as the fact.

The rule now:

- The answer form carries a `PLATFORM:` line beside `Model:`. It holds the model the platform itself reported for the run, copied from the run record and the response header that came with it.
- `PLATFORM` is what the gate checks, against the same approved-model list it has always used. A verdict whose platform statement names an unapproved route is INVALID.
- `Model:` is still required, and it is recorded and audited. It no longer decides whether a verdict counts.
- A verdict whose `Model:` line names an unapproved model is accepted when its `PLATFORM:` line names an approved one, and the disagreement between the two lines is part of the record rather than a reason to discard the review.
- This rule takes effect at midnight at the start of 20 December 2026 in Mohamed's timezone, Africa/Cairo, which is `2026-12-19T22:00:00Z`. A verdict whose trusted GitHub `created_at` timestamp is at or after that instant must carry a `PLATFORM:` line naming an approved route; otherwise it is INVALID. If the creation timestamp is absent, malformed or has no timezone, the gate treats the verdict as new and requires the approved `PLATFORM:` line. A verdict created before that instant is judged on its `Model:` line alone: it must name an approved model, and a `PLATFORM:` line does not change that legacy test. The comparison uses the normalized UTC instant so the boundary is the same for every runner.

## The run settings are what gate; neither model line in the block decides

Ruled by Mohamed Ashraf as Owner on 21 December 2026 (D-101), on the evidence of the previous section and of the day it broke again.

The rule above moved the check from the model's own statement to the platform's, and kept it inside the reviewer's block. On 21 December that also failed, and the same way: four passes on one head, on one selector, produced four different pairs of lines - `GitHub Actions`, `macOS arm64`, `Gemini 1.5 Pro`, and one that named the approved selector - while AI Studio's run settings named `gemini-3.5-flash-lite` for every one of them. The one pass that named the approved model was the pass where the operator had described in the prompt what the line meant. A field that has to be told what to say is not evidence of anything.

The rule now:

- The gate does not read `PLATFORM:` or `Model:` from the verdict block, and neither line is required. The block may carry them or not; nothing depends on either.
- Everything else is required and validated exactly as before: `VERDICT`, `HEAD` naming the pull request's head exactly, `BASE`, `MERGE-BASE`, `DIFF-SHA256`, the required checks, the reviewer account's approval on the exact head, and a written disposition for every finding.
- One operator-attested line is added, in the same comment and outside the block: `RUN: <model id exactly as the run settings show it>`. The gate requires that line to name an approved reviewer, and the comment carries a screenshot of the run settings as its evidence. The id is read off the settings panel, never typed from memory or copied from the block.
- This rule takes effect at `2026-12-21T18:00:00Z`. A verdict created at or after that instant is judged on its `RUN:` line; one created before it keeps the rule it was posted under. Unknown or malformed creation times take the new rule.
- The block remains the reviewer's words and nobody edits it. The `RUN:` line is the operator stating which configuration they ran, which is a fact the operator can establish and the reviewer cannot. The check moved from the weaker source to the stronger one; it was not removed.

What this trades, stated plainly: the `RUN:` line is written by the operator, so it records what the operator ran and not what answered. It is not proof of which model served the run, and nothing on this route is. It is strictly better evidence than either line it replaces, because it is a fact someone can check against a screenshot rather than a guess the reviewer makes about itself.

What this trades, stated plainly: the `PLATFORM:` line is filled in by the person or agent who ran the review, so it is as forgeable as the `Model:` line was. It is better in one specific way and no other - it records what the platform said rather than what the model said about itself, so an honest run cannot be blocked by a model that misreports itself. It is not proof of which model answered, and nothing on this route is. A future change that moves the verdict out of the implementer's hands, so that the gate reads comment authorship instead of any field, would be proof; that is not this change and would replace the approved route.
