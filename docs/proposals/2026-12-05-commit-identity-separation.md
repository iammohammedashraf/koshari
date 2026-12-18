# Proposal: separately attributable commit identities

Status: proposal only, decision-ready. Nothing here has been applied. No credential, token, account,
permission, ruleset or setting is changed by the pull request that carries this document. The Owner
approved the direction on 2026-12-05; this document is the concrete arrangement to say yes or no to.

## The decision requested

Approve, reject or amend the arrangement below. If approved, it is carried out in the order in
"Order of operations", and each step is reversible until the last one.

## Why change anything

One identity, `builderinstinct@gmail.com`, is used by the Director's tooling and by the repository
credential Instinct holds. GitHub's author and committer fields therefore cannot say who wrote a
commit. The cost is concrete: Entry 021 is a governance question that no artifact can settle, so a
reviewer has to accept someone's word. Merges and documentation writes are indistinguishable, so the
record cannot show who passed a gate. One secret serves two parties, so neither can be given access
without the other, and if it leaks the damage is unbounded.

## The identities

| Party | Identity after the change | Keeps | Loses |
| --- | --- | --- | --- |
| Owner | Own account, unchanged | Admin, settings, merges, final authority | Nothing |
| Director | `koshari-director-bot`, a dedicated account | Write access, limited by the `path-guard` check to `docs/inbox/director.md` on every push to every branch, and by the ruleset that requires that check on `main`; read everything | Ability to write any other path |
| Instinct | `koshari-instinct`, a GitHub App installed on this repository | Push branches, open and comment on PRs, read `main`, read CI | Direct pushes to `main`, merges, settings, `actions:write` |
| Gemini, GPT | None | Nothing | Nothing; they read the review package handed to them |

## The protected-file piece, and what it buys

A ruleset on `main` that requires a `path-guard` status check. The check inspects each push, on every
branch, and fails it when a commit whose signature verifies against the Director's public key touches
anything outside `docs/inbox/director.md`. It buys enforcement of the Director's write scope without
relying on behaviour or memory: the scope is a check that runs on every push.

It classifies by the verified signer and never by the author or committer field, because a committer
sets both and whoever holds a credential can write either. A check that read the author field would be
enforcing a claim rather than an identity, and the claim is exactly what the split exists to stop
being taken on trust. A commit with no verified signature fails the check rather than falling back to
the author field: an unsigned commit is the case the author field cannot settle. That is why the
signature requirement has to be live before the check can enforce anything, which is the order the
cutover below follows.

The check does not buy anything about the Owner or Instinct. It is only as strong as the ruleset: the
check must be required on `main`, the ruleset must not list the Director identity as a bypass actor,
and a branch push that fails the check must leave the pull request carrying it unable to satisfy the
required check on `main`. The one gap this leaves is stated rather than implied: a branch the Director
pushes outside its scope is refused by the check, but the boundary that binds a merge is the `main`
ruleset, so the Owner's account remains the only actor that can put such a branch on `main`.

## Signed commits, and what they buy

Requiring signed commits on `main`, with each identity holding its own key. Signing buys a
cryptographic link between a commit and the key a party holds, which metadata editing cannot fake and
which survives a rewritten author field. It does not establish who the human was: it proves possession
of a key, which is why it only helps once each party has its own key. Cost is key management: one key
per identity, stored where that identity's tooling can use it, and a rotation step in the migration.

## The credential that has to be rotated

The current personal access token held by Instinct's tooling. Rotating it interrupts, for the duration
of the switch: merges, PR comments, issue comments and every repository read Instinct makes. It does
not interrupt the Director's writes once the Director's own identity is in place. The token is revoked
only at the last step, so a failure before then leaves everything working.

## Order of operations

1. Create `koshari-director-bot` and `koshari-instinct`; add the Director account as a collaborator
   with write, install the App on this repository. Nothing else changes yet.
2. Add the `path-guard` check and the signed-commit requirement in report-only mode; run a handful of
   Director commits and Instinct PRs through them and read the results.
3. Switch the Director's tooling to `koshari-director-bot` with its own signing key; confirm a commit
   is attributable and signed before moving on.
4. Switch Instinct's tooling to the App installation token with its own signing key; keep merges on the
   Owner's account.
5. Make the signed-commit requirement blocking on `main` first, and prove it before anything is
   revoked: a push from each identity is rejected when unsigned and accepted when signed, and the
   result is read from the check's own output on real pushes rather than from a run that merely
   stayed green.
6. Make the `path-guard` check required on `main`, once the signature requirement is live and proven,
   because the check classifies by the verified signer and has nothing to classify without it.
7. Revoke the shared token last, and only after both requirements have been observed doing their work
   on real pushes from both identities.

## What breaks if it goes wrong, and how to roll back

- Wrong scope on the Director account: its push is rejected. Roll back by widening the ruleset, which
  the Owner can do; no data is lost.
- App installation missing a permission: Instinct's push or comment fails loudly, and the previous
  token still works until step 7.
- Signing misconfigured: commits are rejected by the ruleset. Roll back by dropping the signed-commit
  requirement for that identity and re-signing nothing; history is untouched.
- Lockout risk is confined to step 7. Everything before it leaves the old credential valid, so the
  rollback is "do not do step 7".

## What this does not do

It does not rewrite history. Commits already made keep their ambiguous metadata, and a mapping note
records that the split happened on a given date. It changes no credential, token, account, permission,
ruleset or setting by itself.

## Effort

Two identities, one ruleset, two small workflow files, two signing keys, one cutover session of about
half a day. Reversible until step 7: the shared token stays valid through every step before it, so the
rollback for anything that goes wrong earlier is "do not do step 7".
