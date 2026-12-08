# Changes to the verdict gate's own definition

The verdict gate runs on `pull_request`, so its workflow and the scripts it runs come
from the pull request's merge ref. `ci/verdict-gate-guard.sh` fails when a pull request
changes any of those files, unless the base branch already records the change here.

This file is the record. A row is added by a change that lands on `main` before the pull
request it exempts, so a pull request cannot write its own exemption: the guard reads
this file from the base branch.

What a row has to say: the pull request number, what changed in the gate's definition and
why, and who decided it. A row without that is not an exemption.

Two fields are required, in this file's rows and in every pull request body that goes out
through the Owner's account: **who authorised it** and **who acted**. Both carry a value
that names a person or a role: authorisation names the person whose decision it is and the
record of that decision, and the acting field names who did the work, which for our work is
Instinct acting for Mohamed. A signature line is neither field. A body or a row that leaves
either one blank is not ready for review, and it is not an exemption. `.github/pull_request_template.md`
carries both as the first section of every new body, so a body that omits them is visibly
incomplete rather than quietly so. This was directed by Mohamed on 7 December 2026, after he
found posts made through his account that carried a signature line and no statement of who
had authorised them.

| Pull request | What changed | Why | Decided by |
| --- | --- | --- | --- |
| PR #192 | The guard's protected inventory grows from four files to nine. Added: `.github/workflows/verdict-status.yml`, `.github/workflows/ci.yml`, `ci/verdict-status.py`, `ci/verdict-status-selftest.py`, `ci/verdict-gate-guard-selftest.sh`. The merge-hold files stay out until their own design is accepted. | A control outside the inventory can be removed or weakened by an ordinary pull request without the guard noticing. The publisher, its workflow, its tests and the wiring that runs the guard's own regression evidence all sat outside it. | Mohamed, Telegram approval at 20:13 on 7 December 2026, on ruling 5 of the Director's ten rulings, issue 3 comment 7491305951 |
| PR #210 | The guard's protected inventory grows from nine files to ten, adding `.github/workflows/verdict-recalc.yml`, the empty pull-request workflow the publisher watches. `ci/verdict-status.py` and `ci/verdict-status-selftest.py` change so the status is decided from the live claimant set: a head with no single open owner publishes failure, a pull request that closes without merging withdraws the approval on its head, and `.github/workflows/verdict-status.yml` resolves the event before gating and keys concurrency on the head SHA. | A commit status belongs to a commit, not to a pull request, so a success written for one pull request outlives it and a later pull request at the same head can inherit it (issue 208). These rules narrow that window and correct the state immediately after every event that can move the owner. They do not close it: the Director's ruling of 8 December 2026 keeps issue 208 open and keeps `verdict/gemini-approval` advisory, so this is defence in depth, not the boundary. | Authorised by Mohamed, through Main at 09:28 on 8 December 2026, on the Director's rulings on issue 3 (comment 7507910076) and on issue 208 (comments 7509369339 and 7509470045). Acted by Instinct acting for Mohamed. |
