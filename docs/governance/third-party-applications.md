# Third-party application access

Status: adopted by the owner (Telegram 62868849, relayed by the Director), 5 December 2026. It applies to every third-party OAuth application and GitHub App installation that can act on the owner's GitHub account or on any repository under the owner's control.

The register this rule requires is [application-register.md](application-register.md).

## Rules

1. **Default deny.** No third-party application holds write access to a repository under the owner's control unless the owner has approved a named, specific exception. Read-only is the default. An application that is present in an authorisation list is not thereby approved.

2. **Least privilege.** An approved exception is scoped to the narrowest permission set and the narrowest repository set that delivers the approved purpose. Broader access than the purpose needs is not approved even when it is the only access an application offers; in that case the answer is a different application, or none.

3. **No implicit approval.** Signing in with GitHub, using a site's free or read-only features, an application's own description of what it does, its popularity, or the fact that it has been authorised for a long time does not approve write access. Approval is a recorded decision by the owner.

4. **Register.** Every authorised application is recorded in [application-register.md](application-register.md) with its name and publisher, its type (OAuth app or GitHub App installation), its exact permissions or scopes as GitHub states them, the repositories it can reach, its purpose, the authority that approved it and the date, its review status and its revocation status. Verified facts are recorded as verified. Anything inferred, such as what a scope permits beyond the words on the page, is labelled as inference.

5. **Review.** The register is reviewed once a month, whenever an application's permissions or purpose materially change, and whenever a new application is authorised. An application holding write access without a recorded approval comes to the owner as a decision. It is not left in place, and it is not treated as approved because nobody objected.

6. **Existing grants are not approved by this rule.** Every grant that exists when this rule is adopted starts as unreviewed and must be reviewed and classified as retain, narrow, replace or revoke. Adopting the rule approves nothing that already exists.

7. **Revocation is the owner's.** Nothing revokes or alters an existing authorisation except on the owner's word, or on authority the owner has expressly delegated and that is recorded and scoped.

8. **Authority.** The owner holds ultimate authority over this matter. The Director may act only on authority the owner has expressly delegated, and the delegation is recorded and scoped to what it covers. A delegation for one decision is not a standing grant for the class. A delegation in force is recorded below, with its date and its scope.

9. **What branch protection does not do.** Branch protection governs the protected branch under its rules. It does not neutralise a write-capable application. An application with write access can still push other branches, open pull requests, change workflows, or interfere with repository work. The exact-head review gate stays separate and is not a substitute for controlling what can write.

10. **Record keeping.** Approval, narrowing and revocation are each recorded in the register with the date and the authority behind them. An application's permissions are re-read from GitHub's own pages when the register is reviewed, not taken from the application's documentation.

## Delegations in force

- **Third-party application matter.** Delegated by the owner to the Director (Telegram 62868849, 5 December 2026). The scope is the subject of this document: the register and its review, the classification of each existing grant, the recommendation on each one, and the decisions recorded in the register. It does not extend to any other repository setting and it is not authority over any other class of decision.

## Out of scope

Personal access tokens, deploy keys and the `GITHUB_TOKEN` that a workflow run receives are not third-party applications. They are governed by the repository's own settings and by review of what the workflows do, and this rule neither approves nor restricts them.

## What this rule does not do

It does not revoke anything, it does not change any account setting, and it does not classify any existing grant as safe. Those are decisions, and under rules 6 and 7 they are the owner's.
