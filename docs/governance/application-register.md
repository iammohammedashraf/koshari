# Application register

The rule this register serves is [third-party-applications.md](third-party-applications.md).

Snapshot of the owner's GitHub account, taken 5 December 2026 from GitHub's own settings pages: Settings, then Applications, then Authorized OAuth Apps and Installed GitHub Apps. Permissions below are copied as GitHub states them. Nothing here is an approval. Every entry is **unreviewed**, which is the state rule 6 requires an existing grant to start in.

Purpose, approving authority and approval date are recorded as "not recorded" wherever the owner has not stated one. An unrecorded purpose is not a purpose, and an unrecorded approval is not an approval.

An entry stays in the register after its authorisation is revoked, because the rule requires what was granted and what happened to it, not only what is authorised today. GitShine is that case: four OAuth apps were authorised when this snapshot was taken, three are now.

## OAuth apps

| Application | Publisher | Permissions as GitHub states them | Repository access | Last used | Review | Revocation |
| --- | --- | --- | --- | --- | --- | --- |
| GitShine | yanismiraoui (gitshine.com) | Access public repositories; Read all user profile data; Access user email addresses (read-only) | Public repositories | Never used | unreviewed | Revoked by owner authorisation (Telegram 62868849), verified absent from the authorised list 2026-12-05 12:48 EET |
| coderabbitai OAuth App | coderabbitai (coderabbit.ai) | Read org and team membership, read org projects; Access user email addresses (read-only) | None listed | Never used | unreviewed | Active |
| GitHub Android | github | Full control of orgs and teams, read and write org projects; Access notifications; Full control of projects; Read team discussions; Full control of private repositories; Update all user data; Update github action workflows | All repositories the account can reach, through full control of private repositories | Within the last two weeks | unreviewed | Active |
| Instinct | instinct-co (instinct.co) | Full control of private repositories | All private repositories the account can reach | Within the last week | unreviewed | Active |

## GitHub App installations

| Application | Publisher | Permissions as GitHub states them | Repository access | Review | Revocation |
| --- | --- | --- | --- | --- | --- |
| ChatGPT Codex Connector | openai | Read: checks, commit statuses, metadata. Read and write: actions, code, issues, pull requests, workflows | All repositories, current and future | unreviewed | Active |
| coderabbitai | coderabbitai | Read: actions, discussions, merge queues, metadata. Read and write: checks, code, commit statuses, issues, pull requests, workflows | Selected repositories: two, this repository and one other | unreviewed | Active |

## Inference, kept apart from the verified list

- `public_repo`, which GitHub shows as "Access public repositories", is documented by GitHub as including write access to public repositories. The page for GitShine does not say read or write, so the write capability is an inference from GitHub's scope definition, not a statement on the page.
- "Full control of private repositories" reaches private repositories only. This repository is public, so that grant is not the mechanism by which an application can write to it.
- Which applications can write to this repository, on the verified facts: the ChatGPT Codex Connector, through all-repository access, and the coderabbitai GitHub App installation, through its repository selection.

## Open questions the register does not answer

- What each application is for. No purpose is recorded for any of the six, and the review that classifies them has not happened.
- Whether any of the six was approved by the owner at the time it was authorised. None of them has a recorded approval.
- Nothing open for GitShine: the authorisation is gone from the list, and the entry records when that was verified.
