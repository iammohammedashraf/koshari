# Application register

The rule this register serves is [third-party-applications.md](third-party-applications.md).

Snapshot of the owner's GitHub account, taken 5 December 2026 from GitHub's own settings pages: Settings, then Applications, then Authorized OAuth Apps and Installed GitHub Apps. Nothing here is an approval. Every grant starts **unreviewed** in the sense of rule 6; the decisions recorded in section (d) are separate from that review.

An entry stays in the register after its authorisation is revoked, because the rule requires what was granted and what happened to it, not only what is authorised today. GitShine is that case: four OAuth apps were authorised when this snapshot was taken, three are now.

The register keeps four things apart, because they are established in four different ways and they fail differently: what GitHub states, what a scope definition implies, what an installation is configured to reach, and what has actually been decided and done.

## (a) Permissions confirmed by GitHub

Copied from the application's own page on GitHub. These are the words on the page, not an interpretation of them.

| Application | Publisher | Type | Permissions as GitHub states them | Last used |
| --- | --- | --- | --- | --- |
| GitShine | yanismiraoui (gitshine.com) | OAuth app | Access public repositories; Read all user profile data; Access user email addresses (read-only) | Never used |
| coderabbitai OAuth App | coderabbitai (coderabbit.ai) | OAuth app | Read org and team membership, read org projects; Access user email addresses (read-only) | Never used |
| GitHub Android | github | OAuth app | Full control of orgs and teams, read and write org projects; Access notifications; Full control of projects; Read team discussions; Full control of private repositories; Update all user data; Update github action workflows | Within the last two weeks |
| Instinct | instinct-co (instinct.co) | OAuth app | Full control of private repositories | Within the last week |
| ChatGPT Codex Connector | openai | GitHub App installation | Read: checks, commit statuses, metadata. Read and write: actions, code, issues, pull requests, workflows | Not recorded |
| coderabbitai | coderabbitai | GitHub App installation | Read: actions, discussions, merge queues, metadata. Read and write: checks, code, commit statuses, issues, pull requests, workflows | Not recorded |

## (b) Permissions inferred from scope definitions

Inference, not a statement on the page. Each line names the label GitHub shows, the scope it maps to, and what that scope is documented to permit.

- **"Access public repositories" is `public_repo`.** GitHub documents `public_repo` as read and write access to public repositories. Inference: this grant is write-capable on public repositories. It applied to GitShine until its revocation.
- **"Full control of private repositories" is `repo`.** GitHub documents the `repo` scope as read and write access to public **and** private repositories of the account. The label is confirmed by GitHub; the mapping from the label to `repo` is inferred from GitHub's scope documentation. Inference: **Instinct and GitHub Android can read and write this repository**, and every other repository the account owns, public or private. Nothing here says they cannot.
- **The coderabbitai OAuth App shows no repository scope.** Its listed permissions are organisation membership, organisation projects and read-only email addresses. Inference: it holds no repository content access. That is an inference from the absence of a repository scope, and it is not verified.

## (c) Repository access confirmed by installation configuration

For a GitHub App installation, this is set on GitHub's installation page and is not inferred.

- **ChatGPT Codex Connector:** all repositories, current and future. At the time of this snapshot that includes this repository.
- **coderabbitai:** selected repositories, two: `iammohammedashraf/koshari` and one other repository.
- **OAuth apps:** repository access is not configured per installation. It follows the scope, which is why section (b) carries the weight for those four.

## (d) Actions status

What has been decided, and whether it has been verified as done. A decision is not a completion.

| Application | Decision | Status |
| --- | --- | --- |
| GitShine | Revoked by owner authorisation | **Completed**, verified absent from the authorised list 2026-12-05 12:48 EET |
| ChatGPT Codex Connector | Narrowed to this repository only; approved exception; review-only role, and its write permissions do not expand that role | **Pending**: the repository selection has not been read back after the change |
| coderabbitai GitHub App | Narrowed to this repository only, removing the other repository; approved advisory exception; never a merge gate; residual write capability recorded rather than assumed away | **Pending**: the repository selection has not been read back after the change |
| Instinct OAuth App | High-risk temporary exception; used only for approved work on this repository; migration to a repository-limited route to be investigated | **Exception recorded; migration pending investigation** |
| GitHub Android | Retained as a first-party exception | **Decided**; no change made |
| coderabbitai OAuth App | Retained, carried in the monthly review | **Decided**; no change made |

## Decisions in detail

**ChatGPT Codex Connector.** Approved as an exception, with its repository access narrowed to this repository alone. Its role is review only: it reads code and comments. The write permissions it holds do not widen that role, and nothing in the approved purpose needs them. The narrowing is a decision that has not yet been verified on GitHub's installation page, so the status above stays pending until it is read back.

**coderabbitai GitHub App.** Approved as an advisory exception, narrowed to this repository alone; the second repository is removed from its selection. It is never a merge gate and no merge depends on it. Its write permissions are recorded as residual capability rather than treated as harmless, because the approved advisory role does not require them and they remain until GitHub's permission model offers something narrower.

**Instinct OAuth App.** A high-risk temporary exception. The grant is `repo`, which is full control of private repositories, and it is the broadest thing in this register. It is used only for approved work on this repository. Migrating to a route that is limited to this repository is to be investigated; until that investigation lands, the exception is temporary and not settled.

**GitHub Android.** Retained as a first-party exception, on the basis that it is GitHub's own client.

**coderabbitai OAuth App.** Retained and carried in the monthly review. It shows no repository scope, so the review is about whether it should exist at all rather than about narrowing it.

**GitShine.** Revoked. Its `public_repo` scope was write-capable, it could not be narrowed through GitHub's authorisation interface, and the feature it was authorised for does not need the authorisation.

## Open questions

- Whether the Codex Connector and coderabbitai repository selections have actually been changed. Both decisions are recorded and neither is verified.
- Whether a repository-limited route exists for the Instinct OAuth App, and what it would cost in capability.
- Nothing open for GitShine: the authorisation is gone from the list, and the entry records when that was verified.
