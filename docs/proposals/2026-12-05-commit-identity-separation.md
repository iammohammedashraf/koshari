# Proposal: separately attributable commit identities

Status: proposal only. Nothing in this document has been applied. No credential, token, account,
permission, ruleset or repository setting is changed by the pull request that carries it. The Owner
decides whether any of it happens.

## The problem, as the record shows

One identity, `builderinstinct@gmail.com`, is used by more than one party:

- the Director's own documentation commits, which the Director has said it made (`d48d003` Entry 020,
  `4377f97` Entry 022, `8f91bb4` Entry 023);
- every merge made through the repository credential (`bfda31a` PR 66, `a4c7ea4` PR 64, `ae27bf8`
  PR 68, `2e369e0` PR 69, `8f72cf9` PR 70);
- `9ae4fa1` (Entry 021), which no party has claimed.

GitHub's author and committer fields therefore cannot answer "who wrote this commit". The metadata is
consistent and correct and still says nothing useful.

## What the current arrangement costs

- **A governance question becomes unanswerable by design.** Entry 021 is the worked example: the
  Director identified three commits it made and could not speak for the fourth, and no artifact exists
  that settles it. A reviewer has to accept someone's word, and a reviewer who does not want to do
  that has no way forward.
- **Merges and documentation writes look identical.** The record cannot show who passed a gate, or
  whether a gate was passed at all, because the same identity performs both.
- **One secret, two parties.** Rotating or losing it interrupts both at once, and neither can be given
  access without giving the other access.
- **No way to bound the damage** if it leaks: it can do everything either party can do.

## What each party actually needs

| Party | Needs to | Never needs |
| --- | --- | --- |
| Owner | Final authority; approve merges and permission changes | Nothing removed; keeps admin |
| Director | Append `docs/inbox/director.md`; read the repository and issues | Code writes, settings, merges |
| Instinct | Push branches, open PRs, comment, read `main`, run CI | Direct writes to `main`, self-approval, settings |
| Gemini, GPT | Read the review package handed to them | Any repository access |

## The smallest permission set that covers it

**Director identity.** A dedicated account or GitHub App with repository write, and nothing else: no
admin, no `actions:write`, no settings, no merge. Its write scope is enforced by a ruleset on `main`
that requires a `path-guard` status check. That check fails any push whose commits are authored by
that identity and touch any path outside `docs/inbox/director.md`. The scope lives in a check that
runs on every push, not in a bypass list, so there is nothing to remember to apply.

**Instinct identity.** A dedicated account or App with `contents:write` on branches,
`pull_requests:write` and `issues:write`: no admin, no `actions:write`, no settings, no direct pushes
to `main`. Merge authority stays with the Owner identity. If it is ever delegated to the Instinct
identity, it should be through a required `review-verdict` status set by the Owner or the Director,
plus green CI on the same head, so Instinct still cannot approve its own work.

**Owner identity.** Keeps admin, settings and merges until the two above have run in parallel long
enough to trust.

## What breaks if it changes

- Commits already made keep their metadata. Their attribution stays ambiguous, and rewriting history
  to fix that would be worse than the ambiguity.
- The Director's tooling has to be re-pointed at the new identity, and the old credential revoked only
  after the cutover, or access is lost mid-flight.
- If Instinct gains merge rights without the `review-verdict` check, the independent-review gate
  becomes advisory without anyone deciding that it should.

## How to migrate without losing history or access

1. Create the two identities; add them as collaborators with the roles above.
2. Add the `path-guard` and `review-verdict` checks in report-only mode and run a handful of PRs and
   Director commits through them.
3. Switch the Director's tooling to its identity; confirm its commits are attributable.
4. Switch Instinct's pushes; leave merges on the Owner identity.
5. Revoke the shared credential last, and record the cutover date in `decisions.md` as a new entry.
   Existing entries are not edited.

## Effort

Two accounts or Apps, two small workflow files, one ruleset, and one cutover session. The migration is
reversible until step 5.

## What this proposal does not do

It does not change any credential, token, account access, repository permission, ruleset or setting,
and it does not rewrite history. It exists so the Owner and the Director can accept, reject or amend a
concrete arrangement instead of an idea.
