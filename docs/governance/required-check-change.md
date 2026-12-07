# The required-check change for the exact-head verdict (D-052)

Prepared 7 December 2026 for the Owner. This document records the change in the exact strings GitHub holds, so the decision can be taken on what is actually there. Nothing in it changes branch protection. That change is the Owner's, and it has not been made.

## 1. What publishes the check

- Workflow: `.github/workflows/verdict-status.yml`, job `verdict-status`.
- It runs from the default branch only. The checkout is `ref: ${{ github.event.repository.default_branch }}` with `sparse-checkout: ci`, so a pull request's own code is never checked out, built or run. A pull request cannot change the definition that judges it.
- Triggers: `issue_comment` on created, edited and deleted; `push`; `workflow_dispatch`. The push trigger exists because a commit status is attached to a SHA: a force-push back onto a head that once carried green would otherwise restore that green with no comment event to recalculate it.
- Permissions declared: `contents: read`, `issues: read`, `pull-requests: read`, `statuses: write`.

## 2. The exact status context string

```
verdict/gemini-approval
```

Source: `ci/verdict-status.py`, line 32, `CONTEXT = os.environ.get("VERDICT_STATUS_CONTEXT", "verdict/gemini-approval")`. The workflow does not set `VERDICT_STATUS_CONTEXT`, so the default string above is what publishes. The slash is part of the context and the string is matched exactly.

## 3. The identity that publishes it

The workflow's own token, `github.token` (the `GITHUB_TOKEN` of the run). GitHub attributes it to the **GitHub Actions** app, and every status read back from the API shows `creator.login` as `github-actions[bot]`.

This is the part that has to match the rule: every required check in this repository is restricted to the GitHub Actions app (section 4). A status published with any other credential, including the repository's personal access token, lands on the head and never satisfies the check. That is why the workflow uses `github.token` and nothing else.

## 4. The required-check set on `main` before the change

Read from Settings, Branches, the rule named `main` (rule id 87423237, "Currently applies to 1 branch"), at 12:55 EET on 7 December 2026. "Require status checks to pass before merging" is on. The required checks, in the order the page lists them, each with the **GitHub Actions** app selected:

1. `verify`
2. `benchmark-paths`
3. `emulator-smoke`
4. `motion-paths`
5. `docs-verify`

The rest of the rule, as observed on the same page: require a pull request before merging **on**; require approvals **off**; dismiss stale approvals **off**; require review from code owners **off**; require approval of the most recent reviewable push **off**; require branches to be up to date before merging **off**; require conversation resolution **off**; require signed commits **off**; require linear history **off**; require deployments **off**; lock branch **off**; do not allow bypassing the above settings **on**; allow force pushes **off**; allow deletions **off**.

## 5. The set after the change

The same five, unchanged, plus one:

6. `verdict/gemini-approval`, with the **GitHub Actions** app selected.

Nothing else on the rule changes. Bypass stays disabled.

## 6. Evidence that the context has been observed on real pull requests

Both states have been published on real heads, by the workflow, read back from the commit-status API:

| Pull request | Head | State | Published | Run |
| --- | --- | --- | --- | --- |
| 187 | `d2074db0eb9384d325f67bc18f587ac783a20a7b` | success | 2026-12-07 09:12:51Z | https://github.com/iammohammedashraf/koshari/actions/runs/47787645117 |
| 189 | `bf08972a49e77724c7ef0029dafe2d7aa6b1b3ae` | failure | 2026-12-07 10:55:15Z | https://github.com/iammohammedashraf/koshari/actions/runs/47804868034 |
| 190 | `9fd2184f774e96662f9abb034714c2dcaae22a24` | failure | 2026-12-07 10:52:37Z | https://github.com/iammohammedashraf/koshari/actions/runs/47804418915 |
| 191 | `5dc756e9ddc6b4af9ea81cd9d935b0783ce2d26e` | failure | 2026-12-07 10:52:06Z | https://github.com/iammohammedashraf/koshari/actions/runs/47804350358 |

The success on 187 is an APPROVE naming that exact head. The failures on 189, 190 and 191 are "no current approval" on those heads at the time of writing, which is the intended reading: the check reports what is true rather than what is hoped.

Heads whose verdicts were posted before this workflow existed, 185, 186 and 188, carry no status at all. A required check with no status is unsatisfied, so those three would block on this check until it publishes on their current heads.

## 7. What the change would do

It would make the check mechanically true rather than procedurally true: a pull request could not be merged through the interface until an APPROVE naming its exact current head exists, and a later push would move the head and leave the new one without a status. Two consequences worth seeing before it is made:

- Every open pull request is blocked until it carries a verdict on its current head. That is the intent of D-052, and it means the queue is blocked on reviews, not on code.
- If the workflow cannot read the pull request, the head, the comment history or the verdict, it publishes nothing or publishes failure. Either way the check is unsatisfied and the pull request is blocked. That is fail-closed by design, and it means a GitHub incident can stop merges.

## 8. Rollback

Remove `verdict/gemini-approval` from the required list. Nothing else on the rule changes, and the workflow keeps publishing the status as advisory.

## 9. What was not verified, and why

The branch-protection REST endpoint returns 403 for the repository token (`Resource not accessible by personal access token`), so the five names and the rule settings above are transcribed from the Settings page read in the signed-in browser, with screenshots taken at the same time, rather than from the API. The statuses, the app identity and the run links in section 6 come from the API and are exact.

## 10. The limit this change does not fix

A required check makes the gate mechanical only for whoever is subject to branch protection. With one human identity in the repository, the same credential that publishes the status can also change the rule, and no repository-side check can distinguish the Owner's approval from an assertion that claims to be his. The check raises the cost of a mistake and the visibility of one; it does not create a second person.
