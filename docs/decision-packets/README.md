# Decision packets

Where Instinct prepares evidence for the Director and the Owner before a decision is made. One folder per request. One conversation with the Director; the packet ID is the handle.

## How the Owner uses it

Send the Director one line: "Instinct needs a decision. Review DR-###."

## How the Director finds a packet

1. Open `docs/decision-packets/INDEX.md`. Active requests are at the top.
2. Open `docs/decision-packets/DR-###/packet.md`. It states the exact decision requested and links every piece of evidence.
3. Evidence lives in `docs/decision-packets/DR-###/evidence/` or links to PRs, issues, commits and review comments.
4. Rulings are final only when they appear in `decisions.md` as a `D-###` entry. The packet and the entry reference each other.

## Source-of-truth rules

- `decisions.md` stays the append-only log of FINAL rulings. Packets are requests plus evidence. Do not copy rulings into packets as a second record; link the D-### entry.
- DR IDs are never reused or renumbered. A withdrawn packet keeps its ID with status `withdrawn`.
- Existing Owner decisions and financial policy are never changed by a packet. A change is a new request and, if approved, a new D-### that supersedes the old one by name.
- Issue #3 (Control Room) carries the one-line "Instinct needs a decision: DR-###" notice. Issue #33 is the origin of this workflow.

## Lifecycle

`draft` -> `open` (sent to Director) -> `answered` (ruling recorded in decisions.md) -> `archived` (INDEX moves it to Archived; the folder stays in place).
Other end states: `withdrawn`, `superseded` (name the DR or D that replaces it).

Instinct creates packets, keeps INDEX.md current in the same PR that changes a packet, and records the ruling in decisions.md with the authorizing role and message ID. Instinct does not approve its own packets.

## Approval classes

- Owner: product direction, scope expansion, security-risk acceptance, publication, licensing, exceptional permissions, paid services, real user data, destructive actions, financial policy.
- Director: approval within established boundaries (per decisions.md D-012).
- Instinct: routine research, documentation, approved testing and already-authorized execution. No packet needed.

## What must never go in a packet

Credentials, signing keys, personal financial data, real user data. Redact before committing. Screenshots must come from test data only.

## Evidence conventions

- Text first: reports, test output and verdicts as `.md` or `.txt` (copied verbatim, with the source URL on top).
- Images as `.png` (small; use test data). PDFs allowed when they are the original review report.
- Name files `NN-short-name.ext` so order is clear.
- Link PRs, commits and comments by full URL. For code, link a commit SHA, not a branch.
- Big files: if evidence outgrows the repo, stop and ask the Owner about extra storage. Do not connect any service.

## Known limitation

What the Director's ChatGPT GitHub connector can read (files, PR and issue comments, milestones, images, PDFs) has been verified only for what DR-001 tests. See the "Director access check" in DR-001 and keep this section updated with the result.

## Labels

`decision-request`, `decision-answered`, `owner-approval`, `director-approval`. Optional on any issue or PR that relates to a packet.
