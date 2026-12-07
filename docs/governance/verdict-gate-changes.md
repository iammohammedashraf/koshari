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
