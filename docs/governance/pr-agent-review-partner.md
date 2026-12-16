# PR-Agent: advisory reviewer inside Actions

Status: in force from 16 December 2026. This document records a role. It is not a ruling, it
adds no merge authority, and it changes no financial policy, scope or architecture. Rulings live
in [decisions.md](../../decisions.md); the entry that authorises this role is D-093.

## Authorization

The Owner, Mohamed Ashraf, approved adding the open-source PR-Agent as a reviewer in the app chat
on 16 December 2026 at 09:19:06 EET, message `ingressevent-01M9YVG64HTD00GWGN95X4YH1X`
("فعّله"), answering the proposal to keep review capacity independent of CodeRabbit's one-review-an-hour
limit at zero cost. The decision is recorded as D-093. Instinct configured it and holds the
conversation about it; the Owner is not asked to operate it.

## Role

**Advisory reviewer, second pass.** It reads a pull request through the GitHub API and posts
review findings the way CodeRabbit does: one persistent comment per pull request, edited in place,
and inline comments on the lines it has something to say about.

It is not a reviewer of record. The exact-head verdict from Gemini through AI Studio stays the
only mandatory independent review (D-002, D-009, D-012), and the Code Owner approval stays what
attests that the verdict and the required checks are present on the head being merged (D-054).

## What it is

The open-source PR-Agent project (`qodo-ai/pr-agent`, now `The-PR-Agent/pr-agent`), release 0.51.0
published 30 November 2026, run as a container action from this repository's own workflow,
`.github/workflows/pr-agent.yml`. The image is pinned by digest, not by tag, so a re-pushed tag
cannot change what runs here.

Model: `openai/gpt-oss-120b` on Groq, through the Groq free plan, with `fallback_models` empty so
no second provider or paid model can be reached by a fallback. It is the largest model Groq serves
on that plan (120B parameters, 131k context), chosen over the smaller free models because it is
the one that reads code rather than skimming it.

Why not Gemini, which was the first choice: it is not available to this account at zero cost. Two
keys from two different Google Cloud projects were tried on 16 December 2026 and both returned
`403 The Gemini API free tier is not available for this project`. Enabling billing would make it
work and is a paid decision nobody has made, so the route was abandoned rather than bought. D-093
records it.

Triggers, and only these:

- `pull_request` on opened, reopened and ready-for-review. Not `synchronize`, so a head that moves
  does not buy a pass by itself, and not a draft.
- `issue_comment` when the comment begins with `/review`, from an owner, member or collaborator.
  Any other comment is filtered out by the job's `if` and costs no model call. This arm only
  exists once this file is on the default branch: GitHub starts an `issue_comment` workflow from
  the definition on the default branch and from nowhere else, so until this merges a `/review`
  comment starts nothing. Tried on 16 December 2026 on this very pull request and no run was
  created, which is the evidence for the sentence above.

## Cost

Zero, and nothing here is a place where a charge could appear later: a GitHub-hosted runner on a
public repository, and the Groq free plan, which needs no card on the account (checked in Groq's
own documentation on 16 December 2026). No paid product, no usage-based review, no credit, no
subscription, no self-hosted host, and no spending authorised by this role.

The free plan's published limits for this model, read on Groq's own rate-limits page on
16 December 2026, are 10 requests a minute, 100 requests a day, 8,000 tokens a minute and 200,000
tokens a day. The per-minute token cap is the binding one, so the workflow sets
`max_model_tokens` to 5,000: one review is one model call, a diff larger than that is clipped
rather than sent, and a single review therefore stays inside one minute's allowance instead of
being refused halfway through. At this repository's volume, roughly 3 to 5 pull requests a day and
2 to 7 commits a day, that is a handful of calls and a small fraction of the daily allowance. The
cost of the cap is stated plainly rather than hidden: a very large pull request is reviewed on a
clipped diff. An organisation's exact limits live on its own Limits page, and a run that reaches
one reports the provider's refusal on the pull request through the failure-notice step.

## Exclusions

- **No merge authority.** It does not merge, auto-merge or approve a merge, and it is not a
  required check. Nothing in the workflow touches branch protection or the ruleset.
- **No approval authority.** `enable_auto_approval` is set to `false` explicitly, because 0.51.0's
  `/review` can post an approving review on GitHub when it finds no concerns. Nothing it reports
  counts as an approval.
- **No policy authority.** It cannot change financial policy, product scope or architecture, and it
  is given no standing instruction to argue with an approved decision.
- **No writes to the repository.** Its token reads contents and writes issue and pull-request
  comments. It cannot push, merge, approve or change a setting, and it checks nothing out, builds
  nothing and executes nothing from the pull request.
- **One credential, scoped to this reviewer.** The workflow reads a dedicated repository secret,
  `PR_AGENT_GEMINI_API_KEY`, holding a free-tier Gemini API key created for this role on a Google
  account whose AI Studio offers the free tier. The repository's older `GEMINI_API_KEY` is left
  exactly as it is: it holds a value the Gemini API rejects as not being an API key, and this role
  neither repairs it nor reads it. The key's value is never printed, logged or copied by any step
  of the work; it goes from the vault into the repository secret field and nowhere else.
- **One provider, and only the diff.** The pull request's diff and metadata go to Groq, the only
  provider this reviewer sends anything to. `fallback_models` is empty so no second provider can
  be reached. This is a provider the exact-head verdict does not use: the verdict's code goes to
  Gemini through AI Studio, and Groq receives only what this reviewer sends. Linked-issue analysis is switched off
  (`require_ticket_analysis_review: false`), because with it on a pull request that names a
  repository issue sends that issue's body to the model, which is more than this role may
  disclose.
- **No gate of its own.** A red run is a review that did not complete. It is recorded on the pull
  request and it does not block a merge.

## Triage of its findings

Every finding it raises is verified against the implementation and dispositioned on the pull
request as accepted, rejected, deferred or superseded, with the evidence and the reason, before
the exact-head verdict is requested. That is the same precondition D-035 and D-050 set for
CodeRabbit's findings, and it applies to this reviewer for the same reason: a finding nobody has
answered is not a finding that was considered.

What differs, and is stated so a green run is not read as more than it is: the mechanical
disposition check, `ci/coderabbit-disposition-check.py`, reads CodeRabbit's reviews and comments
only. This reviewer's findings are dispositioned procedurally, by the agent carrying the pull
request, and no check enforces it.

## Security boundary

This workflow runs on `pull_request`, so the definition that executes comes from the pull request's
merge ref and a pull request can change it. It also runs on `issue_comment`, where the definition
is the default branch's but the secret is present whatever the pull request's origin is. Both arms
therefore ask the API whose repository the head branch belongs to, and refuse any head that is not
a branch in this repository before the credentialed step runs: a fork's pull request gets no review
and no key is used. That is the same boundary `ci.yml` and `verdict-gate.yml` already run on. It is
detection for ordinary work, not a tamper-proof line, and this document does not claim otherwise.

A run that fails posts one short notice on the pull request with the run link. This is a step of
the workflow rather than something PR-Agent does: on an automatic run 0.51.0 suppresses its own
failure comment, so without the step a red check would be the only trace and it would say nothing
about what happened.

## Evaluation

Over the next ten substantive pull requests Instinct tracks the same things it tracks for
CodeRabbit: correct actionable findings, false positives, findings another reviewer independently
confirmed, material defects it caught that others missed, duplicates and noise. The result is a
report and a recommendation. It does not extend this role's authority.
