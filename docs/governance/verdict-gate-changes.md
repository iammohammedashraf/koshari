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
| PR #215 | The guard's protected inventory grows from nine files to ten, adding `.github/CODEOWNERS`. `ci/verdict-gate-guard-selftest.sh` grows with it so a silent widening still fails, and `README.md` names the file in the list it describes. | The merge boundary this repository is moving to rests on `.github/CODEOWNERS` naming @reviewagent1, the account that approves and never opens a pull request here, so a pull request could delete that file and remove the boundary in the same merge that would have needed it. A control that removes the control has to be inside the inventory, not outside it. | Authorised by Mohamed, in his Telegram message 77476897 of 8 December 2026 at 09:52 EET that the matter stays with the Director, and his Telegram message 77496210 of the same day, which makes the approver a separate GitHub account under Instinct's control that approves and never opens a pull request here, and the Director's ruling on issue 208 (comment 7509972000) for the mechanism, recorded as D-054 in pull request 213, which lands before this row so the citation resolves on main. Acted by Instinct acting for Mohamed. |
| PR #210 | The guard's protected inventory grows from ten files to eleven, adding `.github/workflows/verdict-recalc.yml`. | The publisher watches the recalc workflow, so opening, reopening, synchronizing, marking ready, converting to draft and closing a pull request all recalculate the status (issue 208). Deleting or weakening that workflow would silence the recalculation while the publisher went on reporting green, so it sits inside the inventory rather than outside it. | Authorised by Mohamed, the repository Owner, through Main at 17:27 EET on 8 December 2026, on the Director's rulings on issue 208 (comment 7509972000) and the audit of PR #210. Acted by Instinct acting for Mohamed. |
| Correction to the PR #210 row | The row for PR #210 above says the Owner authorised that exemption at 17:27 EET on 8 December 2026. He authorised nothing at that time. The requirement for the exemption is the Director's ruling on issue 208 (comment 7509972000), which carries an id and resolves. The authority to land it is the Owner's standing instruction to merge what Instinct judges sound, given on Telegram, in his private chat with Instinct, on 8 December 2026 at 09:59:44 EET, in these words: “لو انت شايف ان الدمج تمام ادمج. بس راجع قرارك كويس بأقوي موظفينك”. Instinct's archive holds the transcript of that message and no numeric message id alongside it, so the citation is its channel, its time and its text. It was acted by Instinct acting for Mohamed. The rest of that row stands. | The record exists to establish who decided, and the row as written attributed to the Owner a decision he did not make at a time he made none. The Director reads these rows. This file is append-only, so the correction is appended rather than edited into the row it corrects. | Decided by the Director's ruling on issue 208 (comment 7509972000), under the Owner's standing instruction of 8 December 2026 at 09:59:44 EET on Telegram, cited above by channel, time and text because no numeric id exists to cite. Acted by Instinct acting for Mohamed. |
