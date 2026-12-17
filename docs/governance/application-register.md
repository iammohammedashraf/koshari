# Application register

The rule this register serves is [third-party-applications.md](third-party-applications.md).

Snapshot of the owner's GitHub account, taken 5 December 2026 from GitHub's own settings pages: Settings, then Applications, then Authorized OAuth Apps and Installed GitHub Apps. Nothing here is an approval. Every grant starts **unreviewed** in the sense of rule 6; the decisions recorded in section (d) are separate from that review.

An entry stays in the register after its authorisation is revoked, because the rule requires what was granted and what happened to it, not only what is authorised today. GitShine is that case: four OAuth apps were authorised when this snapshot was taken, three are now.

Two installation selections were read back on GitHub's own installation pages after a fresh reload on 5 December 2026 at about 12:51 EET, and section (d) records that read-back. Nothing else in this register changed because of it.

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

- **ChatGPT Codex Connector:** selected repositories, this repository only: `iammohammedashraf/koshari` is the single selection, read back on GitHub's installation page after a fresh reload on 2026-12-05 at about 12:51 EET. It was all repositories, current and future, when the snapshot above was taken. Restricting an installation's reach is not a reduction of its permissions: the permission set in section (a) is unchanged, because GitHub's interface does not lower an installed app's permissions.
- **coderabbitai:** selected repositories, this repository only, read back on GitHub's installation page after a fresh reload on 2026-12-05 at about 12:51 EET. It was two selected repositories when the snapshot above was taken, this one and one other; the other was removed. Its permission set in section (a) is unchanged for the same reason, so the write permissions it holds remain recorded as residual capability.
- **OAuth apps:** repository access is not configured per installation. It follows the scope, which is why section (b) carries the weight for those four.

## (d) Actions status

What has been decided, and whether it has been verified as done. A decision is not a completion.

| Application | Decision | Status |
| --- | --- | --- |
| GitShine | Revoked by owner authorisation | **Completed**, verified absent from the authorised list 2026-12-05 12:48 EET |
| ChatGPT Codex Connector | Narrowed to this repository only; approved exception; review-only role, and its write permissions do not expand that role | **Completed**: selected repositories, this repository only, read back 2026-12-05 about 12:51 EET. Permissions unchanged, so its write permissions remain residual capability |
| coderabbitai GitHub App | Narrowed to this repository only, removing the other repository; approved advisory exception; never a merge gate; residual write capability recorded rather than assumed away | **Completed**: selected repositories, this repository only, the other repository removed, read back 2026-12-05 about 12:51 EET. Permissions unchanged, so residual write capability remains. Role extended on 2026-12-05 to first-pass engineering review partner, still advisory; see the role update below |
| Instinct OAuth App | High-risk temporary exception, retained; operating restriction in force from 2026-12-05 that its use is limited to work on this repository; migration to a repository-limited route to be investigated | **Exception recorded, operating restriction in force; migration pending investigation.** Technical access is not restricted by it: `repo` scope, inferred, which is read and write on all of the account's public and private repositories |
| GitHub Android | Retained as a first-party exception, with its broad permissions recorded in section (a) | **Decided**; no change made |
| coderabbitai OAuth App | Retained, carried in the monthly review; no repository access listed in its permissions | **Decided**; no change made |

## Decisions in detail

**ChatGPT Codex Connector.** Approved as an exception, with its repository access narrowed to this repository alone. Its role is review only: it reads code and comments. The write permissions it holds do not widen that role, and nothing in the approved purpose needs them. The narrowing was read back on GitHub's installation page on 2026-12-05 at about 12:51 EET: the installation is set to selected repositories with this repository as the single selection. Its permissions were not reduced by that change, and GitHub's interface does not offer a way to reduce them, so it still holds the write permissions in section (a). Those remain residual capability outside the review-only role it is approved for.

**coderabbitai GitHub App.** Approved as an advisory exception, narrowed to this repository alone; the second repository was removed from its selection and that was read back on GitHub's installation page on 2026-12-05 at about 12:51 EET. It is never a merge gate and no merge depends on it. Its write permissions are recorded as residual capability rather than treated as harmless, because the approved advisory role does not require them and they remain until GitHub's permission model offers something narrower.

**coderabbitai GitHub App, role update.** On 5 December 2026 the Owner approved, and the Director relayed, extending this app's advisory role to first-pass engineering review partner for this repository. The role, its exact scope and its exclusions are in [coderabbit-review-partner.md](coderabbit-review-partner.md). It is still advisory and never a merge gate. Gemini stays the sole mandatory independent reviewer. No installation, repository selection or permission was changed for this role, and no spending was approved. What was checked on 2026-12-05, between about 23:20 and 23:25 EET:

- **Repository boundary, verified.** CodeRabbit's own Repositories page lists one repository, `koshari`, public.
- **Installation permissions, re-read.** GitHub's installation page for `coderabbitai` was read after the Owner approved GitHub's sign-in confirmation on his phone, on 2026-12-05 at about 23:51 EET. It shows read access to actions, discussions, merge queues and metadata, and read and write access to checks, code, commit statuses, issues, pull requests and workflows, with only selected repositories chosen and 1 repository selected, `iammohammedashraf/koshari`. That matches section (a) and section (c). Nothing changed, and the write permissions remain residual capability.
- **Plan, verified from CodeRabbit's billing page.** The organization is on CodeRabbit's default 14-day Advanced trial, which CodeRabbit gives every new organization, not a trial this project chose to start. It ends on 15 December 2026, and the page states that it then moves to Free and nothing is charged. All three usage-based products (usage-based reviews, Deep Scan, the agent) show as not enabled, and they stay that way. Whether public-repository reviews continue on the open-source tier after the trial is checked on 16 December 2026.
- **Repository stars and automatic review.** This line used to record that the repository had 1 star, under a threshold of ten for automatic reviews on public repositories, so a review was triggered by hand. Two things replace it. The star count is 2 as of 8 December 2026, and CodeRabbit's own documentation of why a pull request is not reviewed lists the skip causes and does not include repository stars, while its plans page says open-source projects get reviews on unlimited public repositories with review rate limits varying by the project's community and popularity. **Corrected on 17 December 2026:** that reading was wrong about the cause. On pull request 333 the integration's own comment says "This repository does not receive automatic reviews because it has fewer than 10 stars", and its check completed as `skipped` while the live `.coderabbit.yaml` carries `auto_review.enabled: true`; the review object on pull request 334 came only from a hand request. So the star threshold is the operative cause of an automatic skip here, and the configuration is not. What the evidence showed on 8 December was a second cause, which is now closed: `.coderabbit.yaml` carried `auto_review.enabled: false`, and PR 210's check on 8 December completed as `Review skipped: automatic reviews are disabled`, with the bot comment saying the same. That switch is now on, and the evidence that it took effect is the next pull request's `CodeRabbit` check reporting a review rather than a skip. The same setting also exists in the CodeRabbit app under Reviews > Auto review; the file is the layer this repository controls, and if a later check still reads skipped its message names the reason.

**Instinct OAuth App.** A high-risk temporary exception, retained. The grant is `repo`, which is full control of private repositories, and it is the broadest thing in this register. Its technical reach is every public and private repository on the account. The label GitHub shows is confirmed; the mapping from that label to `repo` is inferred from GitHub's scope documentation, because no raw scope string is shown.

An operating restriction is in force from 2026-12-05: this authorisation is used only for work on this repository. That is an operating rule, not a technical boundary. It limits what the authorised client is permitted to do; it does not stop the grant from reaching other repositories, and nothing here should be read as if it did. Migrating to a route that is limited to this repository is to be investigated; until that investigation lands, the exception is temporary and not settled.

**GitHub Android.** Retained as a first-party exception, on the basis that it is GitHub's own client.

**coderabbitai OAuth App.** Retained and carried in the monthly review. It shows no repository scope, so the review is about whether it should exist at all rather than about narrowing it.

**GitShine.** Revoked. Its `public_repo` scope was write-capable, it could not be narrowed through GitHub's authorisation interface, and the feature it was authorised for does not need the authorisation. Its card was checked after the revocation and works without signing in, so the authorisation was not carrying anything the owner needs (verified by the Director, Telegram 62895644).

## Open questions

- Whether a repository-limited route exists for the Instinct OAuth App, and what it would cost in capability. This is the one open question about that grant; the operating restriction above holds while it is open.
- Nothing open for the Codex Connector and the coderabbitai GitHub App: both selections were read back on 2026-12-05 at about 12:51 EET, and both permission sets are unchanged and recorded above.
- Nothing open for GitShine: the authorisation is gone from the list, the entry records when that was verified, and its card works without it.


