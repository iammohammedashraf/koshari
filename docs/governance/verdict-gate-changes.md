# Changes to the verdict gate's own definition

The verdict gate runs on `pull_request`, so its workflow and the scripts it runs come
from the pull request's merge ref. `ci/verdict-gate-guard.sh` fails when a pull request
changes any of those files, unless the base branch already records the change here.

This file is the record. A row is added by a change that lands on `main` before the pull
request it exempts, so a pull request cannot write its own exemption: the guard reads
this file from the base branch.

What a row has to say: the pull request number, what changed in the gate's definition and
why, and who decided it. A row without that is not an exemption.

| Pull request | What changed | Why | Decided by |
| --- | --- | --- | --- |
| PR #192 | The guard's protected inventory grows from four files to nine. Added: `.github/workflows/verdict-status.yml`, `.github/workflows/ci.yml`, `ci/verdict-status.py`, `ci/verdict-status-selftest.py`, `ci/verdict-gate-guard-selftest.sh`. The merge-hold files stay out until their own design is accepted. | A control outside the inventory can be removed or weakened by an ordinary pull request without the guard noticing. The publisher, its workflow, its tests and the wiring that runs the guard's own regression evidence all sat outside it. | Mohamed, Telegram approval at 20:13 on 7 December 2026, on ruling 5 of the Director's ten rulings, issue 3 comment 7491305951 |
